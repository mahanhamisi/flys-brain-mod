package com.example.mymod.entity;

import com.example.mymod.brain.FlyBrain;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * A small summonable fly whose movement is driven by the shared server-side
 * {@link FlyBrain} LIF simulation.
 */
public class FlyEntity extends Mob {
    private static final EntityDataAccessor<Boolean> DATA_FLYING = SynchedEntityData.defineId(
            FlyEntity.class,
            EntityDataSerializers.BOOLEAN
    );

    public FlyEntity(EntityType<? extends Mob> entityType, Level level) {
        super(entityType, level);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 4.0)
                .add(Attributes.MOVEMENT_SPEED, 0.2)
                .add(Attributes.FLYING_SPEED, 0.2);
    }

    @Override
    protected void registerGoals() {
        // Intentionally no AI goals: the connectome simulation drives movement.
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_FLYING, false);
    }

    public boolean isFlying() {
        return this.entityData.get(DATA_FLYING);
    }

    public void setFlying(boolean flying) {
        this.entityData.set(DATA_FLYING, flying);
        if (!this.level().isClientSide()) {
            this.setNoGravity(flying);
            if (flying && this.onGround()) {
                Vec3 delta = this.getDeltaMovement();
                this.setDeltaMovement(delta.x, 0.12, delta.z);
            }
        }
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (DATA_FLYING.equals(accessor)) {
            this.setNoGravity(this.isFlying());
        }
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (this.level().isClientSide()) {
            return InteractionResult.SUCCESS;
        }

        FlyBrain brain = FlyBrain.get();
        if (!brain.isLoaded()) {
            player.sendSystemMessage(Component.literal("Fly brain is not loaded yet."));
            return InteractionResult.CONSUME;
        }

        if (player.isShiftKeyDown()) {
            brain.applyPreset(FlyBrain.Preset.FLY);
            this.setFlying(true);
            player.sendSystemMessage(Component.literal("Fly brain: FLY"));
        } else {
            brain.applyPreset(FlyBrain.Preset.WALK);
            this.setFlying(false);
            player.sendSystemMessage(Component.literal("Fly brain: WALK"));
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public void travel(Vec3 input) {
        if (this.level().isClientSide()) {
            super.travel(input);
            return;
        }

        FlyBrain brain = FlyBrain.get();
        if (!brain.isLoaded()) {
            super.travel(Vec3.ZERO);
            return;
        }

        float walkLeft = brain.getWalkLeftHz();
        float walkRight = brain.getWalkRightHz();
        float turnLeft = brain.getTurnLeftHz();
        float turnRight = brain.getTurnRightHz();
        float escape = brain.getEscapeHz();

        float turnBias = turnRight - turnLeft;
        float yawRateRad = Math.max(
                -FlyBrain.YAW_GAIN_RAD_S,
                Math.min(FlyBrain.YAW_GAIN_RAD_S, turnBias * FlyBrain.YAW_GAIN_RAD_S)
        );
        float yawDeltaDegrees = (float) Math.toDegrees(yawRateRad) / 20.0f;
        this.setYRot(Mth.wrapDegrees(this.getYRot() + yawDeltaDegrees));
        this.setYHeadRot(this.getYRot());
        this.setYBodyRot(this.getYRot());

        float walkHz = 0.5f * (walkLeft + walkRight);
        float forwardHz = this.isFlying() ? Math.max(walkHz, escape) : walkHz;
        float speedBlocksPerSecond = forwardHz * FlyBrain.WALKING_GAIN_MM_S / 1000.0f;
        float maxSpeed = this.isFlying()
                ? (float) Math.max(0.1, this.getAttributeValue(Attributes.FLYING_SPEED) * 4.0)
                : (float) Math.max(0.1, this.getAttributeValue(Attributes.MOVEMENT_SPEED) * 2.0);
        speedBlocksPerSecond = Math.max(0.0f, Math.min(maxSpeed, speedBlocksPerSecond));
        double speedPerTick = speedBlocksPerSecond / 20.0;

        float yawRadians = this.getYRot() * (float) (Math.PI / 180.0);
        double dx = -Mth.sin(yawRadians) * speedPerTick;
        double dz = Mth.cos(yawRadians) * speedPerTick;

        Vec3 delta = this.getDeltaMovement();
        if (this.isFlying()) {
            double dy = delta.y * 0.85;
            if (this.onGround() && dy < 0.04) {
                dy = 0.06;
            }
            this.setDeltaMovement(dx, dy, dz);
            this.move(MoverType.SELF, this.getDeltaMovement());
            this.setDeltaMovement(dx, dy * 0.9, dz);
        } else {
            double dy;
            if (this.onGround()) {
                dy = -this.getGravity();
            } else {
                dy = (delta.y - this.getGravity()) * 0.98;
            }
            this.setDeltaMovement(dx, dy, dz);
            this.move(MoverType.SELF, this.getDeltaMovement());
            this.setDeltaMovement(dx * 0.6, dy, dz * 0.6);
        }
    }
}
