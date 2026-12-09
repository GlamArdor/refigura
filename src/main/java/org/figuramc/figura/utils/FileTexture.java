package org.figuramc.figura.utils;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import org.lwjgl.BufferUtils;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;

/** A picture from disk (avatar icons), uploaded once and registered under its own id. */
public class FileTexture {

    /** The upload behind each id: the manager never closes an external texture, so a replaced one is closed here. */
    private static final java.util.Map<Identifier, TextureResources> UPLOADED = new java.util.HashMap<>();

    private final Identifier id;

    private FileTexture(NativeImage image, Identifier id) {
        this.id = id;
        // 26.4 has no DynamicTexture: the picture is uploaded as-is and handed to the manager as an external texture
        TextureResources resources;
        try (image) {
            resources = TextureResources.from2dImage(id::toString, image);
        }
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(resources));
        TextureResources old = UPLOADED.put(id, resources);
        if (old != null)
            old.close();
    }

    public static FileTexture of(Path path) throws IOException {
        String s = path.toString();
        Identifier resourceLocation = new FiguraIdentifier("file/" + FiguraIdentifier.formatPath(s));
        return new FileTexture(readImage(path), resourceLocation);
    }

    public static NativeImage readImage(Path path) throws IOException {
        byte[] bytes = IOUtils.readFileBytes(path);
        ByteBuffer wrapper = BufferUtils.createByteBuffer(bytes.length);

        wrapper.put(bytes);
        wrapper.rewind();

        return NativeImage.read(wrapper);
    }

    public Identifier getLocation() {
        return id;
    }
}
