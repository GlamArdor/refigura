package fullrun.mixin;

import de.maxhenkel.voicechat.voice.client.microphone.Microphone;
import de.maxhenkel.voicechat.voice.client.microphone.MicrophoneManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** -Dfullrun.fakemic: Simple Voice Chat gets a microphone that speaks a tone, so the voice events run without anyone talking. */
@Mixin(value = MicrophoneManager.class, remap = false)
public class FakeMicrophoneMixin {
	@Inject(method = "createMicrophone", at = @At("HEAD"), cancellable = true)
	private static void fullrun$fakeMicrophone(CallbackInfoReturnable<Microphone> cir) {
		if (Boolean.getBoolean("fullrun.fakemic"))
			cir.setReturnValue(new FakeMicrophone());
	}

	private static final class FakeMicrophone implements Microphone {
		private static final int FRAME = 960; // 20 ms at 48 kHz
		private boolean open, started;
		private long nextFrame;
		private long sample;

		@Override public void open() { open = true; }
		@Override public void start() { started = true; nextFrame = System.nanoTime(); }
		@Override public void stop() { started = false; }
		@Override public void close() { open = started = false; }
		@Override public boolean isOpen() { return open; }
		@Override public boolean isStarted() { return started; }

		@Override
		public int available() {
			return started && System.nanoTime() >= nextFrame ? FRAME : 0;
		}

		@Override
		public short[] read() {
			nextFrame += 20_000_000L;
			short[] pcm = new short[FRAME];
			for (int i = 0; i < FRAME; i++, sample++) {
				double t = sample / 48000.0;
				double loudness = 0.55 + 0.45 * Math.sin(t * 2 * Math.PI * 0.7); // swells like speech, never silent
				pcm[i] = (short) (9000 * loudness * Math.sin(t * 2 * Math.PI * 220));
			}
			return pcm;
		}
	}
}
