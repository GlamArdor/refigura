package org.figuramc.figura.avatar;

import org.figuramc.figura.lua.api.ClientAPI;

import org.figuramc.figura.config.Configs;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.ints.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.local.LocalAvatarLoader;
import org.figuramc.figura.backend2.NetworkStuff;
import org.figuramc.figura.backend2.ServerPlugin;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;
import org.figuramc.figura.gui.FiguraToast;
import org.figuramc.figura.gui.widgets.lists.AvatarList;
import org.figuramc.figura.lua.api.particle.ParticleAPI;
import org.figuramc.figura.lua.api.sound.SoundAPI;
import org.figuramc.figura.lua.api.world.WorldAPI;
import org.figuramc.figura.utils.EntityUtils;
import org.figuramc.figura.utils.FiguraClientCommandSource;
import org.figuramc.figura.utils.FiguraResourceListener;
import org.figuramc.figura.utils.FiguraText;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Manages all the avatars that are currently loaded in memory, and also
 * handles getting the avatars of entities. If an entity does not have a loaded avatar,
 * the AvatarManager will fetch the avatar and cache it.
 */
public class AvatarManager {

    private static final Map<UUID, UserData> LOADED_USERS = new ConcurrentHashMap<>();
    private static final Set<UUID> FETCHED_USERS = new HashSet<>();

    private static final Int2ObjectMap<Avatar> LOADED_CEM = new Int2ObjectOpenHashMap<>();

    public static final FiguraResourceListener RESOURCE_RELOAD_EVENT = FiguraResourceListener.createResourceListener("resource_reload_event", manager -> executeAll("resourceReloadEvent", Avatar::resourceReloadEvent));

    public static boolean localUploaded = true; // init as true :3
    public static boolean panic = false;

    // Added to reduce look up for entities + fixes trident and arrow that no longer exist in world not being rendered while picked up
    public static Int2ObjectMap<Entity> ENTITY_CACHE = new Int2ObjectOpenHashMap<>();

    // -- panic mode -- // 

    public static void togglePanic() {
        AvatarManager.panic = !AvatarManager.panic;
        FiguraToast.sendToast(FiguraText.of(AvatarManager.panic ? "toast.panic_enabled" : "toast.panic_disabled"), FiguraToast.ToastType.WARNING);
        SoundAPI.getSoundEngine().figura$stopAllSounds();
        ParticleAPI.getParticleEngine().figura$clearParticles(null);
    }

    // -- avatar events -- // 

    public static void tickLoadedAvatars() {
        if (panic)
            return;

        // tick the avatars; other players' ones on worker threads (AvatarJobs)
        List<Avatar> avatars = new ArrayList<>();
        for (UserData user : LOADED_USERS.values()) {
            Avatar avatar = user.getMainAvatar();
            if (avatar != null)
                avatars.add(avatar);
        }
        AvatarJobs.runAll(avatars, avatar -> !avatar.isHost && !avatar.serialOnly, avatar -> {
            FiguraMod.pushProfiler(avatar);
            avatar.tick();
            FiguraMod.popProfiler();
        });

        recoverOverrun(avatars);

        // CEM
        if (LOADED_CEM.isEmpty())
            return;

        // unload entities
        IntSet toBeRemoved = new IntOpenHashSet();

        for (int entityId : LOADED_CEM.keySet()) {
            Entity entity = Minecraft.getInstance().level.getEntity(entityId);
            if (entity != null && entity.isRemoved()) {
                toBeRemoved.add(entityId);
                ENTITY_CACHE.remove(entityId);
            } else if (entity == null) {
                ENTITY_CACHE.remove(entityId);
            }
        }

        for (int entity : toBeRemoved)
            LOADED_CEM.remove(entity);

        // tick entities
        for (Avatar avatar : LOADED_CEM.values()) {
            if (avatar != null) {
                FiguraMod.pushProfiler(avatar);
                avatar.tick();
                FiguraMod.popProfiler();
            }
        }
    }

    public static void executeAll(String src, Consumer<Avatar> consumer) {
        if (panic) return;

        FiguraMod.pushProfiler(FiguraMod.MOD_ID);
        FiguraMod.pushProfiler(src);

        for (UserData user : LOADED_USERS.values()) {
            Avatar avatar = user.getMainAvatar();
            if (avatar != null) {
                FiguraMod.pushProfiler(avatar);
                consumer.accept(avatar);
                FiguraMod.popProfiler();
            }
        }

        for (Avatar avatar : LOADED_CEM.values()) {
            if (avatar != null) {
                FiguraMod.pushProfiler(avatar);
                consumer.accept(avatar);
                FiguraMod.popProfiler();
            }
        }

        FiguraMod.popProfiler(2);
    }

    // -- avatar getters -- // 

    // player will also attempt to load from network, if possible
    public static Avatar getAvatarForPlayer(UUID player) {
        if (panic || Minecraft.getInstance().level == null)
            return null;

        fetchBackend(player);

        UserData user = LOADED_USERS.get(player);
        return user == null ? null : user.getMainAvatar();
    }

    private static Avatar getAvatarForEntity(Entity entity) {
        // get loaded
        Avatar loaded = LOADED_CEM.get(entity.getId());
        if (loaded != null)
            return loaded;

        // new avatar
        Identifier type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        CompoundTag nbt = LocalAvatarLoader.CEM_AVATARS.get(type);
        return nbt == null ? null : loadEntityAvatar(entity, nbt);
    }

    public static Avatar getAvatar(EntityRenderState state) {
        Avatar avatar = getAvatarUnfiltered(state);
        if (avatar != null && Configs.SKIP_SHADOW_PASS.value && ClientAPI.isShadowPass())
            return null; // the shadow keeps the vanilla shape; the avatar is drawn once, in the main pass
        return CrowdControl.hiddenOnDraw(avatar) ? null : avatar;
    }

    private static Avatar getAvatarUnfiltered(EntityRenderState state) {
        if (panic || Minecraft.getInstance().level == null || state == null) return null;

        // asked for by every layer, the nameplate, the shadow... several times per entity and frame: looked up once
        FiguraEntityRenderStateExtension ext = (FiguraEntityRenderStateExtension) state;
        long frame = FiguraMod.frames;
        if (org.figuramc.figura.model.rendering.RenderShortcuts.on && ext.figura$getAvatarFrame() == frame && AvatarJobs.isMain())
            return (Avatar) ext.figura$getAvatar();

        // unfiltered: getAvatar(state) asks crowd control on every call (it may show an avatar again mid-frame)
        Avatar avatar;
        if (state instanceof AvatarRenderState playerRenderState) {
            avatar = getAvatarUnfiltered(GuiPreviews.previewOf(state) != null ? Minecraft.getInstance().player : GuiPreviews.entityById(playerRenderState.id));
        } else {
            Integer id = ext.figura$getEntityId();
            Entity entity = GuiPreviews.previewOf(state) != null ? Minecraft.getInstance().player : id != null ? GuiPreviews.entityById(id) : null;
            avatar = getAvatarUnfiltered(entity);
        }
        if (AvatarJobs.isMain())
            ext.figura$setAvatar(avatar, frame);
        return avatar;
    }

    public static Entity getEntity(EntityRenderState state) {
        if (Minecraft.getInstance().level == null || state == null) return null;

        if (GuiPreviews.previewOf(state) != null)
            return Minecraft.getInstance().player;
        if (state instanceof AvatarRenderState playerRenderState) {
            return GuiPreviews.entityById(playerRenderState.id);
        }
        Integer id = ((FiguraEntityRenderStateExtension)state).figura$getEntityId();
        return id != null ? GuiPreviews.entityById(id) : null;
    }

    // tries to get data from an entity
    // avatars switched off by crowd control look like panic mode to everything that draws them
    public static Avatar getAvatar(Entity entity) {
        Avatar avatar = getAvatarUnfiltered(entity);
        return CrowdControl.isHidden(avatar) ? null : avatar;
    }

    private static Avatar getAvatarUnfiltered(Entity entity) {
        if (panic || Minecraft.getInstance().level == null || entity == null)
            return null;

        UUID uuid = entity.getUUID();

        // load from player (fetch backend) if is a player
        if (entity instanceof Player){
            Avatar avatar = getAvatarForPlayer(uuid);
            if (avatar != null)
                return avatar;
        }

        // otherwise check for CEM
        return getAvatarForEntity(entity);
    }

    // get a loaded avatar without fetching backend or creating a new one
    public static Avatar getLoadedAvatar(UUID owner) {
        if (panic || Minecraft.getInstance().level == null)
            return null;

        UserData user = LOADED_USERS.get(owner);
        return user == null ? null : user.getMainAvatar();
    }

    // the user object Figura shows for this player (not one made elsewhere for the same id)
    public static boolean isLoadedUser(UserData user) {
        return LOADED_USERS.get(user.id) == user;
    }

    // get all main loaded avatars
    public static List<Avatar> getLoadedAvatars() {
        List<Avatar> list = new ArrayList<>();
        for (UserData user : LOADED_USERS.values()) {
            Avatar avatar = user.getMainAvatar();
            if (avatar != null && avatar.nbt != null)
                list.add(avatar);
        }
        return list;
    }

    // -- recovery after the instruction limit -- //

    /** Per player: game tick the script broke on, and game ticks of the reloads made. */
    private static final Map<UUID, long[]> OVERRUN = new HashMap<>();
    private static final int RECOVER_DELAY = 100, RECOVER_WINDOW = 6000, RECOVER_TRIES = 3;
    private static long recoverTick;

    /**
     * Another player's avatar that ran out of instructions in a tick or frame is reloaded from its own nbt a few
     * seconds later, what players otherwise did by hand: near the limit one busy frame stops the script for good.
     * Three times in five minutes at most, so one that runs out every time stays stopped.
     */
    private static void recoverOverrun(List<Avatar> avatars) {
        recoverTick++;
        if (!Configs.RECOVER_OVERRUN.value)
            return;
        for (Avatar avatar : avatars) {
            if (avatar.isHost || !avatar.scriptError || !avatar.overranEvent || avatar.nbt == null)
                continue;
            long[] state = OVERRUN.computeIfAbsent(avatar.owner, id -> new long[]{-1, -RECOVER_WINDOW, -RECOVER_WINDOW, -RECOVER_WINDOW});
            if (state[0] < 0) {
                state[0] = recoverTick;
                continue;
            }
            if (recoverTick - state[0] < RECOVER_DELAY)
                continue;
            int recent = 0;
            for (int i = 1; i < state.length; i++)
                if (recoverTick - state[i] < RECOVER_WINDOW)
                    recent++;
            if (recent >= RECOVER_TRIES)
                continue;
            // the oldest reload makes room for this one
            int oldest = 1;
            for (int i = 2; i < state.length; i++)
                if (state[i] < state[oldest])
                    oldest = i;
            state[oldest] = recoverTick;
            state[0] = -1;
            FiguraMod.LOGGER.info("Reloading the avatar of {} after it ran out of instructions ({} of {} in five minutes)",
                    avatar.entityName, recent + 1, RECOVER_TRIES);
            CompoundTag nbt = avatar.nbt;
            setAvatarNoFetch(avatar.owner, nbt);
        }
    }

    // -- avatar management -- // 

    // removes an loaded avatar
    public static void clearAvatars(UUID id) {
        FETCHED_USERS.remove(id);

        UserData user = LOADED_USERS.get(id);
        if (user != null) user.clear();

        NetworkStuff.clear(id);
        FiguraMod.debug("Cleared avatars of " + id);
    }

    public static void clearCEMAvatars() {
        for (Avatar avatar : LOADED_CEM.values())
            avatar.clean();
        LOADED_CEM.clear();
    }

    // clears ALL loaded avatars, including local
    public static void clearAllAvatars() {
        for (UUID id : LOADED_USERS.keySet())
            clearAvatars(id);

        LOADED_USERS.clear();
        FETCHED_USERS.clear();
        ENTITY_CACHE.clear();
        clearCEMAvatars();

        localUploaded = true;
        AvatarList.selectedEntry = null;
        LocalAvatarLoader.loadAvatar(null, null);
        FiguraMod.LOGGER.info("Cleared all avatars");
    }

    // reloads an avatar
    public static void reloadAvatar(UUID id) {
        if (!localUploaded && FiguraMod.isLocal(id))
            loadLocalAvatar(LocalAvatarLoader.getLastLoadedPath());
        else
            clearAvatars(id);
    }

    // load the local player avatar
    public static void loadLocalAvatar(Path path) {
        UUID id = FiguraMod.getLocalPlayerUUID();

        // clear
        clearAvatars(id);
        FETCHED_USERS.add(id);

        // load
        UserData user = LOADED_USERS.computeIfAbsent(id, UserData::new);
        LocalAvatarLoader.loadAvatar(path, user);

        // mark as not uploaded
        localUploaded = false;
    }

    // load CEM avatar
    public static Avatar loadEntityAvatar(Entity entity, CompoundTag nbt) {
        Avatar targetAvatar = new Avatar(entity);
        targetAvatar.load(nbt);
        LOADED_CEM.put(entity.getId(), targetAvatar);
        AvatarManager.ENTITY_CACHE.putIfAbsent(entity.getId(), entity);
        return targetAvatar;
    }

    // load CEM avatar
    public static Avatar loadEntityAvatar(EntityRenderState entity, CompoundTag nbt) {
        Avatar targetAvatar = new Avatar(entity);
        targetAvatar.load(nbt);
        Integer id = entity instanceof AvatarRenderState playerRenderState ? playerRenderState.id : ((FiguraEntityRenderStateExtension)entity).figura$getEntityId();
        LOADED_CEM.put(id, targetAvatar);
        AvatarManager.ENTITY_CACHE.putIfAbsent(id, WorldAPI.getCurrentWorld().getEntity(id));
        return targetAvatar;
    }

    // set an user's avatar
    public static void setAvatar(UUID id, CompoundTag nbt) {
        try {
            UserData user = LOADED_USERS.computeIfAbsent(id, UserData::new);
            clearAvatars(id);
            user.loadAvatar(nbt);
        } catch (Exception e) {
            FiguraMod.LOGGER.error("Failed to set avatar for " + id, e);
        }
    }

    // set an user's avatar that did not come from the backend and must not be replaced by it
    public static void setAvatarNoFetch(UUID id, CompoundTag nbt) {
        setAvatar(id, nbt);
        FETCHED_USERS.add(id);
    }

    // get avatar from the backend
    private static void fetchBackend(UUID id) {
        if (FETCHED_USERS.contains(id))
            return;

        FETCHED_USERS.add(id);

        // plugin mode: others come from the server channel only
        if (ServerPlugin.skipFetch(id))
            return;
        // and the own avatar of a player without the backend is the one in the channel
        if (ServerPlugin.canUpload() && FiguraMod.isLocal(id) && !NetworkStuff.isConnected()) {
            ServerPlugin.Channel channel = ServerPlugin.channel;
            if (channel != null)
                channel.loadOwn();
            return;
        }

        if (EntityUtils.checkInvalidPlayer(id)) {
            FiguraMod.debug("Voiding userdata for " + id);
            return;
        }

        UserData user = LOADED_USERS.computeIfAbsent(id, UserData::new);

        FiguraMod.debug("Getting userdata for " + id);
        NetworkStuff.getUser(user);
    }

    // -- badges -- // 

    public static Pair<BitSet, BitSet> getBadges(UUID id) {
        UserData user = LOADED_USERS.get(id);
        if (user == null)
            return null;

        Pair<BitSet, BitSet> badges = user.getBadges();
        if (badges != null)
            return badges;

        badges = Badges.emptyBadges();
        user.loadBadges(badges);
        return badges;
    }

    // -- command -- // 

    public static LiteralArgumentBuilder<FiguraClientCommandSource> getCommand() {
        // root
        LiteralArgumentBuilder<FiguraClientCommandSource> root = LiteralArgumentBuilder.literal("set_avatar");

        // source
        RequiredArgumentBuilder<FiguraClientCommandSource, String> target = RequiredArgumentBuilder.argument("target", StringArgumentType.word());

        // target
        RequiredArgumentBuilder<FiguraClientCommandSource, String> source = RequiredArgumentBuilder.argument("source", StringArgumentType.word());
        source.executes(context -> {
            String s = StringArgumentType.getString(context, "source");
            String t = StringArgumentType.getString(context, "target");

            UUID sourceUUID, targetUUID;
            try {
                sourceUUID = UUID.fromString(s);
                targetUUID = UUID.fromString(t);
            } catch (Exception e) {
                context.getSource().figura$sendError(Component.literal("Failed to parse uuids"));
                return 0;
            }

            UserData user = LOADED_USERS.get(sourceUUID);
            Avatar avatar = user == null ? null : user.getMainAvatar();
            if (avatar == null || avatar.nbt == null) {
                context.getSource().figura$sendError(Component.literal("No source Avatar found"));
                return 0;
            }

            if (LOADED_USERS.get(targetUUID) != null) {
                if (FiguraMod.isLocal(targetUUID)) {
                    context.getSource().figura$sendError(Component.literal("Cannot set your own avatar this way; use '/figura load' instead"));
                    return 0;
                }
                setAvatar(targetUUID, avatar.nbt);
                context.getSource().figura$sendFeedback(Component.literal("Set avatar for " + t));
                return 1;
            }

            Entity targetEntity = EntityUtils.getEntityByUUID(targetUUID);
            if (targetEntity == null) {
                context.getSource().figura$sendError(Component.literal("Target entity not found"));
                return 0;
            }

            loadEntityAvatar(targetEntity, avatar.nbt);
            return 1;
        });
        target.then(source);

        // build root
        root.then(target);
        return root;
    }
}
