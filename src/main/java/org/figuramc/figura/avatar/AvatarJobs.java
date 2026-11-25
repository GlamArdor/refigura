package org.figuramc.figura.avatar;

import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.model.rendering.buffer.RecordingBufferSource;
import org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Draws the avatars of other players on worker threads.
 * <p>
 * Avatars are independent of each other (each has its own Lua runtime, model and renderer), so while the
 * game thread walks the entities, each avatar's RENDER event, part callbacks and geometry go to a worker
 * and are recorded into the avatar's own buffer. At the end of the entity pass the game thread waits for
 * them and hands the recorded geometry to the collector, in the order the entities came.
 * <p>
 * Whatever a script calls that is not known to be safe off the game thread (sounds, particles, textures,
 * chat, files, pings...) is sent to the game thread and the worker waits for the answer, so scripts see the
 * same results as before. The game thread answers while it waits for the workers, and also whenever it needs
 * an avatar whose job is still running (see {@link Avatar#awaitJob()}).
 */
public final class AvatarJobs {
    private static final ExecutorService POOL = Executors.newFixedThreadPool(threads(), new java.util.concurrent.ThreadFactory() {
        private final AtomicInteger n = new AtomicInteger();

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Figura Avatar " + n.incrementAndGet());
            t.setDaemon(true);
            // below the game thread: when the machine is busy, the game thread must not wait for a core
            t.setPriority(Thread.NORM_PRIORITY - 2);
            return t;
        }
    });
    private static final LinkedBlockingQueue<Runnable> MAIN_TASKS = new LinkedBlockingQueue<>();
    private static final List<Job> FRAME = new ArrayList<>();
    private static final ConcurrentLinkedQueue<RecordingBufferSource> RECORDERS = new ConcurrentLinkedQueue<>();
    /** Recorders whose geometry was submitted but not copied into the frame's buffers yet, with the pass they came from. */
    private static final List<Object[]> IN_FLIGHT = new ArrayList<>();

    /** For tests and the F3 screen: time the game thread waited at the end of entity passes, the slowest job, pass count. */
    public static long waitedNanos, longestJobNanos, passes;
    /** For tests: wall time of the entity passes (from beginWorldPass to the end of endWorldPass) and their count. */
    public static long entityPassNanos, entityPasses;
    private static long passStart;

    private static volatile Thread mainThread;
    private static boolean inWorldPass;
    /** How deep the game thread is in answering a worker's call; see {@link #servicing()}. */
    private static int servicing;

    private AvatarJobs() {
    }

    private static int threads() {
        // about one per physical core, leaving room for the game thread and the chunk builders
        int logical = Runtime.getRuntime().availableProcessors();
        return Math.max(2, Math.min(6, logical / 2));
    }

    private record Job(Avatar avatar, OrderedSubmitNodeCollector collector, RecordingBufferSource recorder, Future<?> future, long[] nanos, Throwable[] error) {
    }

    /** Script calls carried over to the game thread, by method (for the F3 screen and tests). */
    public static final java.util.Map<String, java.util.concurrent.atomic.LongAdder> CARRIED = new java.util.concurrent.ConcurrentHashMap<>();

    public static void countCarried(java.lang.reflect.Method method) {
        CARRIED.computeIfAbsent(method.getDeclaringClass().getSimpleName() + "." + method.getName(), k -> new java.util.concurrent.atomic.LongAdder()).increment();
    }

    public static boolean isMain() {
        Thread main = mainThread;
        return main == null || Thread.currentThread() == main;
    }

    /** Whether avatars drawn right now may go to a worker: only inside the world's entity pass. */
    public static boolean canDispatch() {
        return inWorldPass && Configs.PARALLEL_AVATARS.value && Thread.currentThread() == mainThread;
    }

    // -- the entity pass --

    public static void beginWorldPass() {
        mainThread = Thread.currentThread();
        passStart = System.nanoTime();
        // recorders free again once vanilla has copied their geometry; a frame that never got drawn lets them go too
        for (java.util.Iterator<Object[]> it = IN_FLIGHT.iterator(); it.hasNext(); ) {
            Object[] entry = it.next();
            RecordingBufferSource recorder = (RecordingBufferSource) entry[0];
            if (recorder.idle() || passes - (Long) entry[1] > 3) {
                recorder.abandonPending();
                recorder.reset();
                RECORDERS.offer(recorder);
                it.remove();
            }
        }
        if (!FRAME.isEmpty()) {
            // the last pass broke off before its end: its collector is gone, just let the jobs finish
            for (Job job : FRAME) {
                waitFor(job.future);
                job.avatar.job = null;
                job.recorder.reset();
                RECORDERS.offer(job.recorder);
            }
            FRAME.clear();
        }
        inWorldPass = true;
    }

    /** Waits for every avatar drawn in this pass and submits what they recorded. */
    public static void endWorldPass() {
        inWorldPass = false;
        try {
            finishPass();
        } finally {
            entityPassNanos += System.nanoTime() - passStart;
            entityPasses++;
        }
    }

    private static void finishPass() {
        if (FRAME.isEmpty())
            return;
        long waitStart = System.nanoTime();
        for (Job job : FRAME)
            waitFor(job.future);
        waitedNanos += System.nanoTime() - waitStart;
        long longest = 0;
        for (Job job : FRAME)
            longest = Math.max(longest, job.nanos[0]);
        longestJobNanos += longest;
        passes++;
        for (Job job : FRAME) {
            Avatar avatar = job.avatar;
            avatar.job = null;
            if (job.error[0] != null) {
                // drawn wrong or not at all this frame; from now on this avatar stays on the game thread
                avatar.serialOnly = true;
                FiguraMod.LOGGER.warn("Avatar of {} failed on a worker thread, drawing it on the game thread from now on", avatar.entityName, job.error[0]);
            } else {
                try {
                    // read in place by the callbacks, so the recorder waits in IN_FLIGHT until they have run
                    job.recorder.submitOwned(job.collector);
                } catch (Exception e) {
                    FiguraMod.LOGGER.error("Failed to submit avatar of {}", avatar.entityName, e);
                }
            }
            if (avatar.owner != null)
                FiguraSubmitter.COST.computeIfAbsent(avatar.owner, k -> new long[2])[0] += job.nanos[0];
            IN_FLIGHT.add(new Object[]{job.recorder, passes});
        }
        FRAME.clear();
        runMainTasks();
    }

    /**
     * Runs the avatar's draw on a worker. {@code work} gets the buffer to record into; everything that
     * touches shared game state must already have been done by the caller on the game thread.
     */
    public static void dispatch(Avatar avatar, OrderedSubmitNodeCollector collector, java.util.function.Consumer<RecordingBufferSource> work) {
        RecordingBufferSource recorder = RECORDERS.poll();
        if (recorder == null)
            recorder = new RecordingBufferSource();
        recorder.reset();
        long[] nanos = new long[1];
        Throwable[] error = new Throwable[1];
        RecordingBufferSource rec = recorder;
        Future<?> future = POOL.submit(() -> {
            long start = System.nanoTime();
            try {
                work.accept(rec);
                // into the buffers' own vertex format here, so the game thread only copies memory
                rec.encode();
            } catch (Throwable t) {
                error[0] = t;
            } finally {
                nanos[0] = System.nanoTime() - start;
            }
        });
        avatar.job = future;
        FRAME.add(new Job(avatar, collector, recorder, future, nanos, error));
    }

    /**
     * Runs {@code action} for every avatar, the ones {@code onWorker} allows on worker threads and the rest on
     * this (the game) thread, and returns when all are done. Used for the tick, where the game thread has
     * nothing else to do meanwhile.
     */
    public static void runAll(Iterable<Avatar> avatars, java.util.function.Predicate<Avatar> onWorker, java.util.function.Consumer<Avatar> action) {
        mainThread = Thread.currentThread();
        List<Avatar> parallel = new ArrayList<>();
        List<Future<?>> futures = new ArrayList<>();
        List<Throwable[]> errors = new ArrayList<>();
        for (Avatar avatar : avatars) {
            if (!Configs.PARALLEL_AVATARS.value || !onWorker.test(avatar) || avatar.job != null)
                continue;
            Throwable[] error = new Throwable[1];
            Future<?> future = POOL.submit(() -> {
                try {
                    action.accept(avatar);
                } catch (Throwable t) {
                    error[0] = t;
                }
            });
            avatar.job = future;
            parallel.add(avatar);
            futures.add(future);
            errors.add(error);
        }
        for (Avatar avatar : avatars)
            if (!parallel.contains(avatar))
                action.accept(avatar);
        for (int i = 0; i < parallel.size(); i++) {
            waitFor(futures.get(i));
            Avatar avatar = parallel.get(i);
            avatar.job = null;
            if (errors.get(i)[0] != null) {
                avatar.serialOnly = true;
                FiguraMod.LOGGER.warn("Avatar of {} failed on a worker thread, running it on the game thread from now on", avatar.entityName, errors.get(i)[0]);
            }
        }
        runMainTasks();
    }

    // -- calls from workers that belong on the game thread --

    /** Runs {@code call} on the game thread and returns its result; right away when already there. */
    public static <T> T callOnMain(Callable<T> call) throws Exception {
        if (isMain())
            return call.call();
        CompletableFuture<T> result = new CompletableFuture<>();
        MAIN_TASKS.add(() -> {
            try {
                result.complete(call.call());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get();
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex)
                throw ex;
            if (cause instanceof Error err)
                throw err;
            throw e;
        }
    }

    public static void runOnMain(Runnable run) {
        try {
            callOnMain(() -> {
                run.run();
                return null;
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** On the game thread: waits until {@code future} is done, answering the workers' calls meanwhile. */
    public static void waitFor(Future<?> future) {
        while (!future.isDone()) {
            Runnable task;
            try {
                task = MAIN_TASKS.poll(200, TimeUnit.MICROSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (task != null)
                service(task);
        }
        runMainTasks();
    }

    /**
     * True while the game thread runs a call for a worker. The worker that asked still holds its avatar,
     * so nothing may wait for a job then (it could be that very worker); see {@link Avatar#awaitJob()}.
     */
    public static boolean servicing() {
        return servicing > 0;
    }

    private static void service(Runnable task) {
        servicing++;
        try {
            task.run();
        } finally {
            servicing--;
        }
    }

    private static void runMainTasks() {
        Runnable task;
        while ((task = MAIN_TASKS.poll()) != null)
            service(task);
    }
}
