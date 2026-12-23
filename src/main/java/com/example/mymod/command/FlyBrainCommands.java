package com.example.mymod.command;

import com.example.mymod.brain.FlyBrain;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

public final class FlyBrainCommands {
    private FlyBrainCommands() {
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
                dispatcher.register(Commands.literal("flybrain")
                        .then(Commands.literal("walk").executes(context ->
                                applyPreset(context.getSource(), FlyBrain.Preset.WALK)))
                        .then(Commands.literal("left").executes(context ->
                                applyPreset(context.getSource(), FlyBrain.Preset.LEFT)))
                        .then(Commands.literal("right").executes(context ->
                                applyPreset(context.getSource(), FlyBrain.Preset.RIGHT)))
                        .then(Commands.literal("fly").executes(context ->
                                applyPreset(context.getSource(), FlyBrain.Preset.FLY)))
                        .then(Commands.literal("status").executes(context -> {
                            CommandSourceStack source = context.getSource();
                            source.sendSuccess(() -> Component.literal(FlyBrain.get().status()), false);
                            return 1;
                        }))
                        .then(Commands.literal("reset").executes(context -> {
                            CommandSourceStack source = context.getSource();
                            FlyBrain brain = FlyBrain.get();
                            if (!brain.isLoaded()) {
                                source.sendFailure(Component.literal("Fly brain is not loaded yet."));
                                return 0;
                            }
                            brain.reset();
                            source.sendSuccess(() -> Component.literal("Fly brain reset."), false);
                            return 1;
                        }))
                ));
    }

    private static int applyPreset(CommandSourceStack source, FlyBrain.Preset preset) {
        FlyBrain brain = FlyBrain.get();
        if (!brain.isLoaded()) {
            source.sendFailure(Component.literal("Fly brain is not loaded yet."));
            return 0;
        }
        brain.applyPreset(preset);
        source.sendSuccess(() -> Component.literal("Fly brain preset: " + preset.name()), false);
        return 1;
    }
}
