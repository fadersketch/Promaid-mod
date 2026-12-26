package com.maidsmart.client;

import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;

/** R2072：复活绕体霜翼枪的发光描边层；复用已验证的发光半透明实体层。 */
public final class AngelFrostwingOutlineLayer extends RenderStateShard {

    private AngelFrostwingOutlineLayer() {
        super("maid_smart_frostwing_outline", () -> {}, () -> {});
    }

    public static RenderType type() {
        return RenderType.entityTranslucentEmissive(AngelFrostwingRenderer.TEXTURE);
    }
}
