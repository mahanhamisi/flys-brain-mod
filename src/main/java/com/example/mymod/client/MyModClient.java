package com.example.mymod.client;

import java.util.ArrayList;
import java.util.List;

import com.example.mymod.MyMod;
import com.example.mymod.brain.FlyBrain;
import com.example.mymod.entity.FlyEntity;
import com.example.mymod.entity.ModEntities;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

public class MyModClient implements ClientModInitializer {
    public static final ModelLayerLocation FLY_LAYER = new ModelLayerLocation(
            Identifier.fromNamespaceAndPath(MyMod.MOD_ID, "fly"),
            "main"
    );
    private static final Identifier FLY_HUD = Identifier.fromNamespaceAndPath(MyMod.MOD_ID, "fly_hud");

    @Override
    public void onInitializeClient() {
        ModelLayerRegistry.registerModelLayer(FLY_LAYER, FlyModel::createBodyLayer);

        ResourceKey<EntityRendererProvider<?>> key = ResourceKey.create(
                ClientRegistries.ENTITY_RENDERER,
                BuiltInRegistries.ENTITY_TYPE.getKey(ModEntities.FLY)
        );
        EntityRendererProvider<FlyEntity> provider = FlyRenderer::new;
        Registry.register(BuiltInClientRegistries.ENTITY_RENDERER, key, provider);

        HudElementRegistry.addLast(FLY_HUD, new FlyBrainHudElement());
    }

    private static class FlyBrainHudElement implements HudElement {
        @Override
        public void extractRenderState(GuiGraphicsExtractor guiGraphics) {
            FlyBrain brain = FlyBrain.get();
            if (brain == null) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.font == null) {
                return;
            }

            List<String> lines = new ArrayList<>();
            List<Integer> colors = new ArrayList<>();

            lines.add("Fly Brain");
            colors.add(0xFFFFD24A);

            String status = brain.status();
            int statusColor;
            if (brain.isLoaded()) {
                statusColor = 0xFF55FF55;
            } else if (brain.isLoading()) {
                statusColor = 0xFFFFFF55;
            } else if (brain.isFailed()) {
                statusColor = 0xFFFF5555;
            } else {
                statusColor = 0xFFAAAAAA;
            }
            lines.add(status);
            colors.add(statusColor);

            lines.add("Neurons: " + brain.getNeuronCount() + "  Edges: " + brain.getEdgeCount());
            colors.add(0xFFAAAAAA);

            if (brain.isFailed()) {
                lines.add(brain.getFailureMessage());
                colors.add(0xFFFF5555);
            } else if (brain.isLoaded()) {
                lines.add(String.format("Walk L/R: %.1f / %.1f Hz", brain.getWalkLeftHz(), brain.getWalkRightHz()));
                colors.add(0xFF55FFFF);
                lines.add(String.format("Turn L/R: %.1f / %.1f Hz", brain.getTurnLeftHz(), brain.getTurnRightHz()));
                colors.add(0xFF55FFFF);
                lines.add(String.format("Escape: %.1f Hz", brain.getEscapeHz()));
                colors.add(0xFF55FFFF);
                lines.add(String.format("MDN: %.1f Hz", brain.getMdnHz()));
                colors.add(0xFF55FFFF);
            } else {
                lines.add("Loading...");
                colors.add(0xFFAAAAAA);
            }

            int x = 2;
            int y = 2;
            int padding = 3;
            int lineWidth = 0;
            for (String line : lines) {
                lineWidth = Math.max(lineWidth, mc.font.width(line));
            }
            int panelWidth = lineWidth + padding * 2;
            int panelHeight = lines.size() * 10 + padding;
            guiGraphics.fill(x, y, x + panelWidth, y + panelHeight, 0x90000000);
            for (int i = 0; i < lines.size(); i++) {
                guiGraphics.text(mc.font, lines.get(i), x + padding, y + padding + i * 10, colors.get(i));
            }
        }
    }
}
