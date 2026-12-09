package com.coloryr.allmusic.client;

import com.coloryr.allmusic.client.core.AllMusicHud;
import com.coloryr.allmusic.client.core.Point2f;
import com.coloryr.allmusic.client.core.render.TextureRender;
import com.coloryr.allmusic.codec.HudPosType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;

public class TexRender extends TextureRender {
    private final Identifier location;
    private TextureHandle sourceTexture;

    public TexRender(String texture) {
        super(texture);
        location = Identifier.fromNamespaceAndPath(AllMusicClient.MODID, texture);

        try {
            TextureContents contents = TextureContents.load(Minecraft.getInstance().getResourceManager(), location);
            width = contents.image().getWidth();
            height = contents.image().getHeight();
            contents.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private TextureHandle texture() {
        if (sourceTexture == null) {
            sourceTexture = Minecraft.getInstance().getTextureManager().getTexture(location);
        }

        return sourceTexture;
    }

    @Override
    public void drawPic(float x, float y, float alpha) {
        Matrix3x2f matrix = new Matrix3x2f();

        float w1 = (float) width / 2;
        float h1 = (float) height / 2;

        matrix.translation(x + w1, y + h1);

        float x0 = -w1;
        float x1 = w1;
        float y0 = -h1;
        float y1 = h1;
        float u0 = 0;
        float u1 = 1;
        float v0 = 0;
        float v1 = 1;

        int color = 0xFFFFFF00 + (int) (255 * alpha);

        TextureHandle texture = texture();

        AllMusicClient.context.guiRenderState.addGuiElement(new FloatRenderState(GuiPipeline.TEXTURED,
                TextureSetup.singleTexture(texture.textureView(), texture.sampler()),
                matrix, x0, y0, x1, y1, u0, u1, v0, v1, color, AllMusicClient.context.scissorStack.peek()));
    }

    @Override
    public void drawPic(float x, float y, float width, float alpha) {
        Matrix3x2f matrix = new Matrix3x2f();

        float w1 = ((float) this.width / 2) * width;
        float h1 = (float) height / 2;

        matrix.translation(x + w1, y + h1);

        float x0 = -w1;
        float x1 = w1;
        float y0 = -h1;
        float y1 = h1;
        float u0 = 0;
        float u1 = width;
        float v0 = 0;
        float v1 = 1;

        int color = 0xFFFFFF00 + (int) (255 * alpha);

        TextureHandle texture = texture();

        AllMusicClient.context.guiRenderState.addGuiElement(new FloatRenderState(GuiPipeline.TEXTURED,
                TextureSetup.singleTexture(texture.textureView(), texture.sampler()),
                matrix, x0, y0, x1, y1, u0, u1, v0, v1, color, AllMusicClient.context.scissorStack.peek()));
    }

    @Override
    public void drawPic(float x, float y, float width, float height, HudPosType dir, float alpha) {
        Point2f point = AllMusicHud.getPos(width, height, x, y, dir);

        float w1 = width / 2;
        float h1 = height / 2;

        Matrix3x2f matrix = new Matrix3x2f().translation(point.x + w1, point.y + h1);

        float x0 = -w1;
        float x1 = w1;
        float y0 = -h1;
        float y1 = h1;
        float u0 = 0;
        float u1 = 1;
        float v0 = 0;
        float v1 = 1;

        int color = 0xFFFFFF00 + (int) (255 * alpha);

        TextureHandle texture = texture();

        AllMusicClient.context.guiRenderState.addGuiElement(new FloatRenderState(GuiPipeline.TEXTURED,
                TextureSetup.singleTexture(texture.textureView(), texture.sampler()),
                matrix, x0, y0, x1, y1, u0, u1, v0, v1, color, AllMusicClient.context.scissorStack.peek()));
    }
}
