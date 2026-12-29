package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.item.DomainItems;
import com.mojang.serialization.Codec;
import net.minecraft.datafixer.DataFixTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateType;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 首次进入世界（每个存档每个玩家一次）自动赠送：领域魔杖（domain_wand）+ 领域管理之书（domain_tome）。
 * 已赠送的玩家 UUID 记在存档的 PersistentState 里，避免反复重进刷物品。
 */
public final class StarterGift {
    private StarterGift() {}

    public static final class GiftStorage extends PersistentState {
        private final Set<UUID> gifted = new LinkedHashSet<>();

        public static final Codec<GiftStorage> CODEC = Codec.list(Codec.STRING).xmap(
                list -> {
                    GiftStorage s = new GiftStorage();
                    for (String str : list) {
                        try {
                            s.gifted.add(UUID.fromString(str));
                        } catch (Exception ignored) {
                        }
                    }
                    return s;
                },
                storage -> storage.gifted.stream().map(UUID::toString).toList()
        );

        public static final PersistentStateType<GiftStorage> TYPE = new PersistentStateType<>(
                "better_biome_display_starter_gift",
                GiftStorage::new,
                CODEC,
                DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

        public GiftStorage() {
        }

        /** 标记已赠送；返回 true 表示这次需要发（之前没发过）。 */
        public boolean markGifted(UUID uuid) {
            if (uuid == null) return false;
            if (gifted.add(uuid)) {
                markDirty();
                return true;
            }
            return false;
        }
    }

    public static void onPlayerJoin(MinecraftServer server, ServerPlayerEntity player) {
        try {
            if (server == null || player == null) return;
            UUID uuid = player.getUuid();
            if (uuid == null) return;
            GiftStorage storage = server.getOverworld().getPersistentStateManager().getOrCreate(GiftStorage.TYPE);
            if (!storage.markGifted(uuid)) return;
            player.giveItemStack(new ItemStack(DomainItems.DOMAIN_WAND));
            player.giveItemStack(new ItemStack(DomainItems.DOMAIN_TOME));
        } catch (Exception e) {
            System.err.println("[BBD] 登录赠送领域魔杖/领域管理之书失败：" + e.getMessage());
        }
    }
}
