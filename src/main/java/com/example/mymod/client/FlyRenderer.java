package com.example.mymod.client;

import com.example.mymod.MyMod;
import com.example.mymod.entity.FlyEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.Identifier;

public class FlyRenderer extends MobRenderer<FlyEntity, FlyRenderState, FlyModel> {
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath(
            MyMod.MOD_ID,
            "textures/entity/fly.png"
    );

    public FlyRenderer(EntityRendererProvider.Context context) {
        super(context, new FlyModel(context.bakeLayer(MyModClient.FLY_LAYER)), 0.15F);
    }

    @Override
    public FlyRenderState createRenderState() {
        return new FlyRenderState();
    }

    @Override
    public void extractRenderState(FlyEntity entity, FlyRenderState state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        state.flying = entity.isFlying();
    }

    @Override
    public Identifier getTextureLocation(FlyRenderState state) {
        return TEXTURE;
    }
}
