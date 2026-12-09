package com.coloryr.allmusic.client;

import com.coloryr.allmusic.client.core.AllMusicHud;
import com.coloryr.allmusic.client.core.Point2f;
import com.coloryr.allmusic.client.core.render.PictureFrameBuffer;
import com.coloryr.allmusic.codec.HudPosType;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.render.TextureSetup;
import org.joml.Matrix3x2fStack;

public class PicRender extends PictureFrameBuffer {
    private static final int USAGE = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING;

    private final int size;

    private GpuTexture sourceTexture;
    private GpuTextureView sourceView;
    private GpuTexture rotateTexture;
    private GpuTextureView rotateView;
    private GpuSampler sampler;

    public PicRender(int size) {
        this.size = size;
    }

    private void ensureTextures() {
        if (sourceTexture != null) {
            return;
        }

        var device = RenderSystem.getDevice();

        sourceTexture = device.createTexture("allmusic source", USAGE, GpuFormat.RGBA8_UNORM, size, size, 1, 1);
        sourceView = device.createTextureView(sourceTexture);

        rotateTexture = device.createTexture("allmusic rotate", USAGE, GpuFormat.RGBA8_UNORM, size, size, 1, 1);
        rotateView = device.createTextureView(rotateTexture);

        sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
    }

    @Override
    public void update(byte[] source, byte[] rotate) {
        if (source == null || rotate == null) {
            return;
        }

        ensureTextures();
        upload(sourceTexture, source);
        upload(rotateTexture, rotate);
    }

    private void upload(GpuTexture texture, byte[] data) {
        try (NativeImage image = NativeImage.read(data)) {
            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();

            if (image.getWidth() == size && image.getHeight() == size) {
                image.writeToGpuTexture(encoder, texture);
            } else {
                try (NativeImage scaled = new NativeImage(size, size, false)) {
                    image.resizeSubRectTo(0, 0, image.getWidth(), image.getHeight(), scaled);
                    scaled.writeToGpuTexture(encoder, texture);
                }
            }

            encoder.submit();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void draw(boolean rotate, int size, float x, float y, int ang, HudPosType dir, float alpha) {
        ensureTextures();

        Point2f point = AllMusicHud.getPos(size, size, x, y, dir);

        Matrix3x2fStack matrix = new Matrix3x2fStack(2);

        float a = (float) size / 2;

        if (rotate) {
            matrix.translation(point.x + a, point.y + a);
            matrix.pushMatrix().rotate((float) Math.toRadians(ang));
        } else {
            matrix.translation(point.x + a, point.y + a);
        }

        float x0 = -a;
        float x1 = a;
        float y0 = -a;
        float y1 = a;
        float u0 = 0;
        float u1 = 1;
        float v0 = 0;
        float v1 = 1;

        int color = 0xFFFFFF00 + (int) (255 * alpha);

        AllMusicClient.context.guiRenderState.addGuiElement(new FloatRenderState(GuiPipeline.TEXTURED,
                TextureSetup.singleTexture(rotate ? rotateView : sourceView, sampler),
                matrix, x0, y0, x1, y1, u0, u1, v0, v1, color, AllMusicClient.context.scissorStack.peek()));
    }

    @Override
    public void dispose() {
        Minecraft.getInstance().execute(this::close);
    }

    private void close() {
        if (sourceView != null) {
            sourceView.close();
            sourceView = null;
        }
        if (sourceTexture != null) {
            sourceTexture.close();
            sourceTexture = null;
        }
        if (rotateView != null) {
            rotateView.close();
            rotateView = null;
        }
        if (rotateTexture != null) {
            rotateTexture.close();
            rotateTexture = null;
        }
    }
}
