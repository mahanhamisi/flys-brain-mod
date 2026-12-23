package com.example.mymod;

import com.example.mymod.brain.FlyBrain;
import com.example.mymod.command.FlyBrainCommands;
import com.example.mymod.entity.FlyEntity;
import com.example.mymod.entity.ModEntities;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SpawnEggItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MyMod implements ModInitializer {
    public static final String MOD_ID = "mymod";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final ResourceKey<Item> FLY_SPAWN_EGG_KEY = ResourceKey.create(
            Registries.ITEM,
            Identifier.fromNamespaceAndPath(MOD_ID, "fly_spawn_egg")
    );

    public static final Item FLY_SPAWN_EGG = Registry.register(
            BuiltInRegistries.ITEM,
            FLY_SPAWN_EGG_KEY,
            new SpawnEggItem(new Item.Properties()
                    .spawns(ModEntities.FLY)
                    .setId(FLY_SPAWN_EGG_KEY))
    );

    @Override
    public void onInitialize() {
        ModEntities.init();

        FabricDefaultAttributeRegistry.register(ModEntities.FLY, FlyEntity.createAttributes());
        FlyBrainCommands.register();

        ServerTickEvents.END_SERVER_TICK.register(server -> FlyBrain.get().tick());
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.SPAWN_EGGS)
                .register(output -> output.accept(FLY_SPAWN_EGG));

        FlyBrain.get().loadAsync();
        LOGGER.info("MyMod initialized; fly brain is loading asynchronously");
    }
}
