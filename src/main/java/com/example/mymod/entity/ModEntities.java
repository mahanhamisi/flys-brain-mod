package com.example.mymod.entity;

import com.example.mymod.MyMod;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class ModEntities {
    public static final ResourceKey<EntityType<?>> FLY_KEY = ResourceKey.create(
            Registries.ENTITY_TYPE,
            Identifier.fromNamespaceAndPath(MyMod.MOD_ID, "fly")
    );

    public static final EntityType<FlyEntity> FLY = Registry.register(
            BuiltInRegistries.ENTITY_TYPE,
            FLY_KEY,
            EntityType.Builder.of(FlyEntity::new, MobCategory.MISC)
                    .sized(0.35f, 0.3f)
                    .noLootTable()
                    .clientTrackingRange(8)
                    .updateInterval(2)
                    .build(FLY_KEY)
    );

    private ModEntities() {
    }

    public static void init() {
        // Ensures class initialization during mod startup.
    }
}
