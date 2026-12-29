package com.example.darksoulsstylepatch;

import com.example.darksoulsstylepatch.client.DspClientMod;
import net.minecraftforge.fml.common.Mod;

@Mod("better_biome_display")
public class Darksoulsstylepatch {

    public Darksoulsstylepatch() {
        // Forge 1.20.1 模组主入口
        // 由 @Mod 自动实例化本类，确保客户端事件正确注册
        DspClientMod.init();
    }
}
