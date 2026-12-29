package com.example.darksoulsstylepatch.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

public class ModKeyBindings {
    public static KeyMapping openSettingsKey;

    public static void register(RegisterKeyMappingsEvent event) {
        openSettingsKey = new KeyMapping(
                "key.better-biome-display.open_settings",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_O,
                KeyMapping.Category.MISC
        );
        event.register(openSettingsKey);
    }
}
