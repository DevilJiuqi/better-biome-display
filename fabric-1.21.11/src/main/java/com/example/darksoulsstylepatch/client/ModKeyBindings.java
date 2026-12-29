package com.example.darksoulsstylepatch.client;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public class ModKeyBindings {
    public static KeyBinding openSettingsKey;

    public static void register() {
        openSettingsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.better-biome-display.open_settings",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_O,
                KeyBinding.Category.MISC
        ));
    }
}