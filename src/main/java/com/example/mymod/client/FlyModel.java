package com.example.mymod.client;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.util.Mth;

public class FlyModel extends EntityModel<FlyRenderState> {
    private final ModelPart bone;
    private final ModelPart body;
    private final ModelPart head;
    private final ModelPart abdomen;
    private final ModelPart leftEye;
    private final ModelPart rightEye;
    private final ModelPart leftWing;
    private final ModelPart rightWing;
    private final ModelPart leftFrontLeg;
    private final ModelPart rightFrontLeg;
    private final ModelPart leftMiddleLeg;
    private final ModelPart rightMiddleLeg;
    private final ModelPart leftBackLeg;
    private final ModelPart rightBackLeg;

    public FlyModel(ModelPart root) {
        super(root);
        this.bone = root.getChild("bone");
        this.body = this.bone.getChild("body");
        this.head = this.bone.getChild("head");
        this.abdomen = this.bone.getChild("abdomen");
        this.leftEye = this.head.getChild("left_eye");
        this.rightEye = this.head.getChild("right_eye");
        this.leftWing = this.bone.getChild("left_wing");
        this.rightWing = this.bone.getChild("right_wing");
        this.leftFrontLeg = this.bone.getChild("left_front_leg");
        this.rightFrontLeg = this.bone.getChild("right_front_leg");
        this.leftMiddleLeg = this.bone.getChild("left_middle_leg");
        this.rightMiddleLeg = this.bone.getChild("right_middle_leg");
        this.leftBackLeg = this.bone.getChild("left_back_leg");
        this.rightBackLeg = this.bone.getChild("right_back_leg");
    }

    public static LayerDefinition createBodyLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        PartDefinition bone = root.addOrReplaceChild(
                "bone",
                CubeListBuilder.create(),
                PartPose.ZERO
        );

        PartDefinition body = bone.addOrReplaceChild(
                "body",
                CubeListBuilder.create()
                        .texOffs(0, 0)
                        .addBox(-2.0F, -2.0F, -2.5F, 4.0F, 4.0F, 5.0F),
                PartPose.offset(0.0F, 20.5F, 0.0F)
        );

        PartDefinition head = bone.addOrReplaceChild(
                "head",
                CubeListBuilder.create()
                        .texOffs(0, 12)
                        .addBox(-1.5F, -1.5F, -1.5F, 3.0F, 3.0F, 3.0F),
                PartPose.offset(0.0F, 20.0F, -3.5F)
        );
        head.addOrReplaceChild(
                "left_eye",
                CubeListBuilder.create()
                        .texOffs(16, 12)
                        .addBox(-0.5F, -1.0F, -0.5F, 1.0F, 2.0F, 1.0F),
                PartPose.offset(1.6F, 0.0F, -1.5F)
        );
        head.addOrReplaceChild(
                "right_eye",
                CubeListBuilder.create()
                        .texOffs(16, 12)
                        .mirror()
                        .addBox(-0.5F, -1.0F, -0.5F, 1.0F, 2.0F, 1.0F),
                PartPose.offset(-1.6F, 0.0F, -1.5F)
        );

        bone.addOrReplaceChild(
                "abdomen",
                CubeListBuilder.create()
                        .texOffs(20, 0)
                        .addBox(-2.5F, -2.0F, -3.0F, 5.0F, 4.0F, 6.0F),
                PartPose.offset(0.0F, 20.5F, 4.5F)
        );

        CubeDeformation wingDeformation = new CubeDeformation(0.001F);
        bone.addOrReplaceChild(
                "left_wing",
                CubeListBuilder.create()
                        .texOffs(0, 24)
                        .addBox(0.0F, 0.0F, -1.0F, 8.0F, 0.0F, 4.0F, wingDeformation),
                PartPose.offsetAndRotation(1.5F, 18.5F, 0.5F, 0.0F, 0.0F, 0.0F)
        );
        bone.addOrReplaceChild(
                "right_wing",
                CubeListBuilder.create()
                        .texOffs(0, 24)
                        .mirror()
                        .addBox(-8.0F, 0.0F, -1.0F, 8.0F, 0.0F, 4.0F, wingDeformation),
                PartPose.offsetAndRotation(-1.5F, 18.5F, 0.5F, 0.0F, 0.0F, 0.0F)
        );

        CubeListBuilder leg = CubeListBuilder.create()
                .texOffs(32, 12)
                .addBox(-0.5F, 0.0F, -0.5F, 1.0F, 3.0F, 1.0F);
        bone.addOrReplaceChild("left_front_leg", leg, PartPose.offset(1.5F, 21.0F, -1.5F));
        bone.addOrReplaceChild("right_front_leg", leg, PartPose.offset(-1.5F, 21.0F, -1.5F));
        bone.addOrReplaceChild("left_middle_leg", leg, PartPose.offset(1.5F, 21.0F, 0.0F));
        bone.addOrReplaceChild("right_middle_leg", leg, PartPose.offset(-1.5F, 21.0F, 0.0F));
        bone.addOrReplaceChild("left_back_leg", leg, PartPose.offset(1.5F, 21.0F, 1.5F));
        bone.addOrReplaceChild("right_back_leg", leg, PartPose.offset(-1.5F, 21.0F, 1.5F));

        return LayerDefinition.create(mesh, 64, 64);
    }

    @Override
    public void setupAnim(FlyRenderState state) {
        super.setupAnim(state);

        float headYaw = state.yRot * (float) (Math.PI / 180.0);
        float headPitch = state.xRot * (float) (Math.PI / 180.0);
        this.head.yRot = headYaw;
        this.head.xRot = headPitch;
        this.abdomen.yRot = -headYaw * 0.15F;

        if (state.flying) {
            float flap = Mth.cos(state.ageInTicks * 1.7F) * 0.55F;
            this.leftWing.zRot = flap;
            this.rightWing.zRot = -flap;
            this.leftWing.yRot = 0.15F;
            this.rightWing.yRot = -0.15F;

            this.bone.y = Mth.cos(state.ageInTicks * 0.6F) * 0.25F;
            this.bone.xRot = 0.08F;

            float tuck = 0.35F;
            this.leftFrontLeg.xRot = tuck;
            this.rightFrontLeg.xRot = tuck;
            this.leftMiddleLeg.xRot = tuck;
            this.rightMiddleLeg.xRot = tuck;
            this.leftBackLeg.xRot = tuck;
            this.rightBackLeg.xRot = tuck;
        } else {
            this.leftWing.zRot = 0.35F;
            this.rightWing.zRot = -0.35F;
            this.leftWing.yRot = 0.65F;
            this.rightWing.yRot = -0.65F;

            this.bone.y = 0.0F;
            this.bone.xRot = 0.0F;

            float swing = Mth.cos(state.walkAnimationPos * 0.6662F) * 1.2F * state.walkAnimationSpeed;
            this.leftFrontLeg.xRot = swing;
            this.rightFrontLeg.xRot = -swing;
            this.leftMiddleLeg.xRot = -swing;
            this.rightMiddleLeg.xRot = swing;
            this.leftBackLeg.xRot = swing;
            this.rightBackLeg.xRot = -swing;
        }
    }
}
