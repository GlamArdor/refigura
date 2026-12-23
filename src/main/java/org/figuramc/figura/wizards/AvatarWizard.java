package org.figuramc.figura.wizards;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManager;
import org.apache.commons.codec.binary.Base64;
import org.figuramc.figura.avatar.local.LocalAvatarFetcher;
import org.figuramc.figura.exporters.BlockBenchModel;
import org.figuramc.figura.exporters.BlockBenchModel.Cube;
import org.figuramc.figura.exporters.BlockBenchModel.Group;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.utils.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.function.BiFunction;
import static org.figuramc.figura.model.ParentType.*;

public class AvatarWizard {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private static String playerTexture = "";
    private static String playerTextureSlim = "";
    private static String capeTexture = "";
    private static byte[] iconTexture;

    private static final BiFunction<ResourceManager, String, String> GET_TEXTURE_DATA = (manager, path) -> {
        byte[] bytes = ResourceUtils.getResource(manager, new FiguraIdentifier(path));
        return bytes != null ? Base64.encodeBase64String(bytes) : "";
    };

    public static final FiguraResourceListener RESOURCE_LISTENER = FiguraResourceListener.createResourceListener("avatar_wizard", manager -> {
        playerTexture = GET_TEXTURE_DATA.apply(manager, "textures/avatar_wizard/texture.png");
        playerTextureSlim = GET_TEXTURE_DATA.apply(manager, "textures/avatar_wizard/texture_slim.png");
        capeTexture = GET_TEXTURE_DATA.apply(manager, "textures/avatar_wizard/cape.png");
        iconTexture = ResourceUtils.getResource(manager, new FiguraIdentifier("textures/avatar_wizard/icon.png"));
    });

    // the add-on's library; the render function is known to lua.natives.TextNatives by its text, keep it as it is
    private static final String EXTRABONE_LIB = """
            -- extrabone_lib from the Figura ExtraBone add-on by AsamiKafune (CC BY-NC-SA 4.0)
            -- https://modrinth.com/mod/figura_extrabone
            -- Bends model parts with Emotecraft emotes. Works in ReFigura, or in Figura with the ExtraBone add-on.

            local boneList = {}
            local function ExtraBoneInit(list)
                boneList = list
            end

            events.RENDER:register(function(delta)
                local uuid = player:getUUID()
                if client:isModLoaded("figuraextrabone") then
                    for key, value in pairs(boneList) do
                        value[1]:rot(vec((ExtraBone.getBone(uuid,value[2])[2] * (180/math.pi)) * -1, 0, 0))
                    end
                end
            end)

            return ExtraBoneInit
            """;

    private static final String BENDABLE_SCRIPT = """

            --bend the elbows, knees and waist with emotes
            local bones = require("extrabone_lib")
            local root = models.model_blend.root
            bones({
                { root.Neck, "body" },
                { root.Body.chest, "torso" },
                { root.LeftShoulder, "body" },
                { root.RightShoulder, "body" },
                { root.LeftShoulder.LeftArm.LArmLower, "leftArm" },
                { root.RightShoulder.RightArm.RArmLower, "rightArm" },
                { root.LeftLeg.LLegLower, "leftLeg" },
                { root.RightLeg.RLegLower, "rightLeg" },
            })
            """;

    private final HashMap<WizardEntry, Object> map = new HashMap<>();

    public void changeEntry(WizardEntry entry, Object value) {
        map.put(entry, value);
    }

    public Object getEntry(WizardEntry entry, Object fallback) {
        return map.getOrDefault(entry, fallback);
    }

    public boolean canBuild() {
        String name = (String) map.get(WizardEntry.NAME);
        return name != null && !name.isBlank();
    }

    public boolean checkDependency(WizardEntry entry) {
        if (entry.dependencies == null)
            return true;

        for (WizardEntry dependency : entry.dependencies) {
            if (!checkDependency(dependency))
                return false;

            if (dependency.type == WizardEntry.Type.CATEGORY)
                continue;

            Object obj = map.get(dependency);
            if (obj == null || !dependency.validate(obj))
                return false;

            boolean bl = switch (dependency.type) {
                case TOGGLE -> (boolean) obj;
                case TEXT -> !((String) obj).isBlank();
                default -> true;
            };
            if (!bl) return false;
        }

        return true;
    }

    /** Bendable limbs are chosen and shown (a toggle keeps its value while what it depends on is off). */
    private boolean isBendable() {
        return WizardEntry.BLEND_MODEL.asBool(map) && checkDependency(WizardEntry.BLEND_MODEL);
    }

    public void build() throws IOException {
        Path folder = write();

        //open file manager
        com.mojang.blaze3d.Blaze3D.openPath(folder);
    }

    /** Writes the avatar and returns its folder. */
    public Path write() throws IOException {
        //file io
        Path root = LocalAvatarFetcher.getLocalAvatarDirectory();
        String name = (String) map.get(WizardEntry.NAME);
        String filename = name.replaceAll(IOUtils.INVALID_FILENAME_REGEX, "_");

        Path folder = root.resolve(filename);
        int i = 1;
        while (Files.exists(folder)) {
            folder = root.resolve(filename + "_" + i);
            i++;
        }

        //metadata
        byte[] metadata = buildMetadata(name);

        //script
        byte[] script = null;
        boolean bendable = isBendable();
        if (WizardEntry.DUMMY_SCRIPT.asBool(map) || bendable)
            script = buildScript();

        //model
        byte[] model = null;
        if (WizardEntry.DUMMY_MODEL.asBool(map))
            model = buildModel();

        //write files
        new IOUtils.DirWrapper(folder)
                .create()
                .write("avatar.json", metadata)
                .write("script.lua", script)
                .write("extrabone_lib.lua", bendable ? EXTRABONE_LIB.getBytes() : null)
                .write(bendable ? "model_blend.bbmodel" : "model.bbmodel", model)
                .write("avatar.png", iconTexture);

        return folder;
    }

    private byte[] buildMetadata(String name) {
        JsonObject root = new JsonObject();

        //name
        root.addProperty("name", name);

        //description
        String description = (String) map.get(WizardEntry.DESCRIPTION);
        root.addProperty("description", description == null ? "" : description);

        //authors
        String authorStr = (String) map.get(WizardEntry.AUTHORS);
        String playerName = Minecraft.getInstance().player.getName().getString();
        String[] authors = authorStr == null ? new String[]{playerName} : authorStr.split(",");
        if (authors.length == 0) authors = new String[]{playerName};

        JsonArray authorsJson = new JsonArray();
        for (String author : authors)
            authorsJson.add(author.trim());

        root.add("authors", authorsJson);

        //color
        root.addProperty("color", "#" + ColorUtils.rgbToHex(ColorUtils.Colors.random().vec));

        //return
        return GSON.toJson(root).getBytes();
    }

    private byte[] buildScript() {
        String script = "-- Auto generated script file --\n";

        boolean hasPlayerModel = WizardEntry.PLAYER_MODEL.asBool(map);

        //bendable limbs
        if (isBendable())
            script += BENDABLE_SCRIPT;

        //only the bendable limbs needed a script
        if (!WizardEntry.DUMMY_SCRIPT.asBool(map))
            return script.getBytes();

        //hide player
        if (hasPlayerModel && WizardEntry.HIDE_PLAYER.asBool(map))
            script += """

                    --hide vanilla model
                    vanilla_model.PLAYER:setVisible(false)
                    """;

        //hide armor
        boolean hideArmor = WizardEntry.HIDE_ARMOR.asBool(map);
        if (hideArmor)
            script += """

                    --hide vanilla armor model
                    vanilla_model.ARMOR:setVisible(false)
                    """;

        //helmet item fix :3
        if (hasPlayerModel && hideArmor && WizardEntry.HELMET_ITEM_PIVOT.asBool(map))
            script += """
                    --re-enable the helmet item
                    vanilla_model.HELMET_ITEM:setVisible(true)
                    """;

        //hide cape
        if (WizardEntry.HIDE_CAPE.asBool(map))
            script += """

                    --hide vanilla cape model
                    vanilla_model.CAPE:setVisible(false)
                    """;

        //hide cape
        if (WizardEntry.HIDE_ELYTRA.asBool(map))
            script += """

                    --hide vanilla elytra model
                    vanilla_model.ELYTRA:setVisible(false)
                    """;

        //empty events
        if (WizardEntry.EMPTY_EVENTS.asBool(map))
            script += """

                    --entity init event, used for when the avatar entity is loaded for the first time
                    function events.entity_init()
                      --player functions goes here
                    end

                    --tick event, called 20 times per second
                    function events.tick()
                      --code goes here
                    end

                    --render event, called every time your avatar is rendered
                    --it have two arguments, "delta" and "context"
                    --"delta" is the percentage between the last and the next tick (as a decimal value, 0.0 to 1.0)
                    --"context" is a string that tells from where this render event was called (the paperdoll, gui, player render, first person)
                    function events.render(delta, context)
                      --code goes here
                    end
                    """;

        //return
        return script.getBytes();
    }

    private byte[] buildModel() {
        boolean hasPlayer = WizardEntry.PLAYER_MODEL.asBool(map);
        boolean hasElytra = WizardEntry.ELYTRA.asBool(map);
        boolean hasCape = WizardEntry.CAPE.asBool(map);
        boolean hasCapeOrElytra = hasCape || hasElytra;
        boolean slim = WizardEntry.SLIM.asBool(map);
        boolean hasArmor = WizardEntry.ARMOR_PIVOTS.asBool(map);
        boolean bendable = isBendable();

        //model
        BlockBenchModel model = new BlockBenchModel("free");

        //textures
        int playerTex = hasPlayer ? model.addImage("Skin", slim ? playerTextureSlim : playerTexture, 64, 64) : -1;
        int capeTex = hasCapeOrElytra ? model.addImage("Cape", capeTexture, 64, 32) : -1;

        //resolution
        if (hasPlayer)
            model.setResolution(64, 64);
        else if (hasCapeOrElytra)
            model.setResolution(64, 32);
        else
            model.setResolution(16, 16);

        //base bones
        Group root = model.addGroup("root", FiguraVec3.of());

        //what the bent torso carries turns around the waist
        FiguraVec3 waist = FiguraVec3.of(0, 18, 0);
        Group neck = bendable ? model.addGroup("Neck", waist, root) : root;
        Group leftShoulder = bendable ? model.addGroup("LeftShoulder", waist, root) : root;
        Group rightShoulder = bendable ? model.addGroup("RightShoulder", waist, root) : root;

        Group head = model.addGroup(Head, FiguraVec3.of(0, 24, 0), neck);
        Group body = model.addGroup(Body, FiguraVec3.of(0, 24, 0), root);
        Group leftArm = model.addGroup(LeftArm, FiguraVec3.of(-5, 22, 0), leftShoulder);
        Group rightArm = model.addGroup(RightArm, FiguraVec3.of(5, 22, 0), rightShoulder);
        Group leftLeg = model.addGroup(LeftLeg, FiguraVec3.of(-1.9, 12, 0), root);
        Group rightLeg = model.addGroup(RightLeg, FiguraVec3.of(1.9, 12, 0), root);

        //the bending halves; without them everything stays on the whole limb
        Group chest = bendable ? model.addGroup("chest", waist, body) : body;
        Group leftForearm = bendable ? model.addGroup("LArmLower", FiguraVec3.of(-5.5, 17.9375, 0), leftArm) : leftArm;
        Group rightForearm = bendable ? model.addGroup("RArmLower", FiguraVec3.of(5.5, 17.9375, 0), rightArm) : rightArm;
        Group leftShin = bendable ? model.addGroup("LLegLower", FiguraVec3.of(-1.9, 5.9375, 0), leftLeg) : leftLeg;
        Group rightShin = bendable ? model.addGroup("RLegLower", FiguraVec3.of(1.9, 5.9375, 0), rightLeg) : rightLeg;

        //player
        if (hasPlayer) {
            generateCubeAndLayer(model, "Hat", FiguraVec3.of(-4, 24, -4), FiguraVec3.of(8, 8, 8), 0.5, head, 0, 0, 32, 0, playerTex);
            generateLimb(model, "Jacket", FiguraVec3.of(-4, 12, -2), FiguraVec3.of(8, 12, 4), chest, body, 16, 16, 16, 32, playerTex);

            FiguraVec3 armSize = FiguraVec3.of(slim ? 3 : 4, 12, 4);
            generateLimb(model, "Left Sleeve", FiguraVec3.of(slim ? -7 : -8, 12, -2), armSize, leftArm, leftForearm, 32, 48, 48, 48, playerTex);
            generateLimb(model, "Right Sleeve", FiguraVec3.of(4, 12, -2), armSize, rightArm, rightForearm, 40, 16, 40, 32, playerTex);

            generateLimb(model, "Left Pants", FiguraVec3.of(-3.9, 0, -2), FiguraVec3.of(4, 12, 4), leftLeg, leftShin, 16, 48, 0, 48, playerTex);
            generateLimb(model, "Right Pants", FiguraVec3.of(-0.1, 0, -2), FiguraVec3.of(4, 12, 4), rightLeg, rightShin, 0, 16, 0, 32, playerTex);
        }

        //cape
        if (hasCape) {
            Group cape = model.addGroup(Cape, FiguraVec3.of(0, 24, 2), root);
            Cube cube = model.addCube("Cape", FiguraVec3.of(-5, 8, 2), FiguraVec3.of(10, 16, 1), cape);
            cube.generateBoxFaces(0, 0, capeTex, 1, 1);
        }

        //elytra
        if (hasElytra) {
            Group elytra = model.addGroup("Elytra", FiguraVec3.of(0, 24, 2), root);

            //left wing
            Group leftElytra = model.addGroup(LeftElytra, FiguraVec3.of(-5, 24, 2), elytra);
            Cube cube = model.addCube(FiguraVec3.of(-5, 4, 2), FiguraVec3.of(10, 20, 2), leftElytra);
            cube.inflate = 1;
            cube.generateBoxFaces(22, 0, capeTex, 1, 1);

            //right wing
            Group rightElytra = model.addGroup(RightElytra, FiguraVec3.of(5, 24, 2), elytra);
            cube = model.addCube(FiguraVec3.of(-5, 4, 2), FiguraVec3.of(10, 20, 2), rightElytra);
            cube.inflate = 1;
            cube.generateBoxFaces(22, 0, capeTex, -1, 1);
        }

        //pivots
        if (WizardEntry.ITEMS_PIVOT.asBool(map)) {
            model.addGroup(LeftItemPivot, FiguraVec3.of(slim ? -5.5 : -6, 12, -2), leftForearm);
            model.addGroup(RightItemPivot, FiguraVec3.of(slim ? 5.5 : 6, 12, -2), rightForearm);
        }

        if (WizardEntry.SPYGLASS_PIVOT.asBool(map)) {
            model.addGroup(LeftSpyglassPivot, FiguraVec3.of(-2, 28, -4), head);
            model.addGroup(RightSpyglassPivot, FiguraVec3.of(2, 28, -4), head);
        }

        if (WizardEntry.HELMET_ITEM_PIVOT.asBool(map)) {
            model.addGroup(HelmetItemPivot, FiguraVec3.of(0, 24, 0), head);
        }

        if (WizardEntry.PARROTS_PIVOT.asBool(map)) {
            model.addGroup(LeftParrotPivot, FiguraVec3.of(-6, 24, 0), chest);
            model.addGroup(RightParrotPivot, FiguraVec3.of(6, 24, 0), chest);
        }

        if (hasArmor) {
            model.addGroup(HelmetPivot, FiguraVec3.of(0, 24, 0), head);
            model.addGroup(ChestplatePivot, FiguraVec3.of(0, 24, 0), body);
            model.addGroup(LeftElytraPivot, FiguraVec3.of(0, 24, 0), chest);
            model.addGroup(RightElytraPivot, FiguraVec3.of(0, 24, 0), chest);
            model.addGroup(LeftShoulderPivot, FiguraVec3.of(-6, 24, 0), leftArm);
            model.addGroup(RightShoulderPivot, FiguraVec3.of(6, 24, 0), rightArm);
            model.addGroup(LeggingsPivot, FiguraVec3.of(0, 12, 0), body);
            model.addGroup(LeftLeggingPivot, FiguraVec3.of(-2, 12, 0), leftLeg);
            model.addGroup(RightLeggingPivot, FiguraVec3.of(2, 12, 0), rightLeg);
            model.addGroup(LeftBootPivot, FiguraVec3.of(-2, 0, 0), leftShin);
            model.addGroup(RightBootPivot, FiguraVec3.of(2, 0, 0), rightShin);
        }

        //return
        return GSON.toJson(model.build()).getBytes();
    }

    /** A limb and its layer: one box, or two halves when the lower half has a group of its own. */
    private static void generateLimb(BlockBenchModel model, String layerName, FiguraVec3 position, FiguraVec3 size, Group upper, Group lower, int x1, int y1, int x2, int y2, int texture) {
        if (upper == lower) {
            generateCubeAndLayer(model, layerName, position, size, 0.25, upper, x1, y1, x2, y2, texture);
            return;
        }
        FiguraVec3 half = FiguraVec3.of(size.x, size.y / 2, size.z);
        for (boolean top : new boolean[]{true, false}) {
            FiguraVec3 from = top ? position.plus(FiguraVec3.of(0, half.y, 0)) : position;
            Group group = top ? upper : lower;
            model.addCube(from, half, group).generateHalfBoxFaces(x1, y1, texture, top);
            Cube layer = model.addCube((top ? "Upper " : "Lower ") + layerName, from, half, group);
            layer.inflate = 0.25;
            layer.generateHalfBoxFaces(x2, y2, texture, top);
        }
    }

    private static void generateCubeAndLayer(BlockBenchModel model, String layerName, FiguraVec3 position, FiguraVec3 size, double inflation, Group parent, int x1, int y1, int x2, int y2, int texture) {
        Cube c = model.addCube(position, size, parent);
        c.generateBoxFaces(x1, y1, texture);
        Cube l = model.addCube(layerName, position, size, parent);
        l.inflate = inflation;
        l.generateBoxFaces(x2, y2, texture);
    }
}
