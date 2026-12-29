package com.example.darksoulsstylepatch;

import com.example.darksoulsstylepatch.client.DspClientMod;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod("better_biome_display")
public class Darksoulsstylepatch {

    public Darksoulsstylepatch(IEventBus modEventBus) {
        // NeoForge 1.21.1 模组主入口
        // 由 @Mod 自动实例化本类并注入 mod 事件总线，确保客户端事件正确注册
        DspClientMod.init(modEventBus);
    }
}
