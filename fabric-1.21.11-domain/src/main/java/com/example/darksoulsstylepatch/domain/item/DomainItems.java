package com.example.darksoulsstylepatch.domain.item;

import com.example.darksoulsstylepatch.domain.DomainMod;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;

/**
 * 领域系统物品注册。
 * 注意：MC 1.21.11 中 Item.Settings 构造时必须显式设置 registryKey（item id），否则会抛 NullPointerException。
 */
public final class DomainItems {
    public static final Identifier WAND_ID = Identifier.of(DomainMod.MOD_ID, "domain_wand");
    public static final Identifier TOME_ID = Identifier.of(DomainMod.MOD_ID, "domain_tome");

    public static final Item DOMAIN_WAND = new DomainWand(
            new Item.Settings()
                    .registryKey(RegistryKey.of(RegistryKeys.ITEM, WAND_ID))
                    .maxCount(1));
    public static final Item DOMAIN_TOME = new DomainTome(
            new Item.Settings()
                    .registryKey(RegistryKey.of(RegistryKeys.ITEM, TOME_ID))
                    .maxCount(1));

    private DomainItems() {}

    public static void register() {
        Registry.register(Registries.ITEM, WAND_ID, DOMAIN_WAND);
        Registry.register(Registries.ITEM, TOME_ID, DOMAIN_TOME);
        ItemGroupEvents.modifyEntriesEvent(ItemGroups.TOOLS).register(entries -> {
            entries.add(DOMAIN_WAND);
            entries.add(DOMAIN_TOME);
        });
    }
}
