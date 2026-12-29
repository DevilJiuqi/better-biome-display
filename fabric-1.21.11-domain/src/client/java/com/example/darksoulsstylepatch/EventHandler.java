package com.example.darksoulsstylepatch;

import com.example.darksoulsstylepatch.client.HudRenderer;
import com.example.darksoulsstylepatch.config.ModConfig;
import com.example.darksoulsstylepatch.domain.client.DomainHudManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

public class EventHandler {
    // ========== 群系模块状态 ==========
    private static Identifier lastBiome = null;
    private static boolean isBiomeFirstLoad = true;

    private static final int BIOME_SWITCH_THRESHOLD = 3;
    private static final int BIOME_CHECK_WINDOW = 60;
    private static final int BIOME_DEBOUNCE_DELAY = 60;

    private static int biomeSwitchCount = 0;
    private static int biomeCheckTimer = 0;
    private static boolean isBiomeQueueLocked = false;
    private static int biomeDebounceTimer = 0;
    private static Identifier biomeFinalBiome = null;
    private static boolean waitingForBiomeFinalHudComplete = false;
    
    private static boolean isBiomeWaitingForChunk = false;
    private static int biomeChunkWaitTimer = 0;

    // ========== 维度模块状态 ==========
    private static Identifier lastDimension = null;
    private static boolean isDimensionFirstLoad = true;
    private static int dimensionFirstLoadDelay = 20; // 首次加载延迟1秒

    private static final int DIMENSION_SWITCH_THRESHOLD = 3;
    private static final int DIMENSION_CHECK_WINDOW = 60;
    private static final int DIMENSION_DEBOUNCE_DELAY = 60;

    private static int dimensionSwitchCount = 0;
    private static int dimensionCheckTimer = 0;
    private static boolean isDimensionQueueLocked = false;
    private static int dimensionDebounceTimer = 0;
    private static Identifier finalDimension = null;
    private static boolean waitingForDimensionFinalHudComplete = false;

    // 维度切换后等待区块加载，使群系/维度同步显示（避免读到未加载区块的默认"平原"群系）
    private static boolean isDimensionWaitingForChunk = false;
    private static int dimensionChunkWaitTimer = 0;
    private static final int DIMENSION_CHUNK_WAIT_TICKS = 100;   // 最大等待5秒（超时保护）

    // 注册最终HUD完成回调（两个模块共用，暂时保留兼容）
    static {
        HudRenderer.setDebounceFinalHudCompleteCallback(() -> {
            // 群系防抖完成
            isBiomeQueueLocked = false;
            waitingForBiomeFinalHudComplete = false;
            biomeFinalBiome = null;
            biomeSwitchCount = 0;
            biomeDebounceTimer = 0;

            // 维度防抖完成
            isDimensionQueueLocked = false;
            waitingForDimensionFinalHudComplete = false;
            finalDimension = null;
            dimensionSwitchCount = 0;
            dimensionDebounceTimer = 0;
        });
    }

    public static void onClientTick(MinecraftClient client) {
        if (client.player == null || client.world == null) return;

        // ========== 维度切换检测（放最前，切换时让群系/维度一起等待区块加载） ==========
        // 首次加载由 tickDimensionDetection 处理，这里跳过
        if (!isDimensionFirstLoad) {
            Identifier curDim = client.world.getRegistryKey().getValue();
            if (curDim != null && !curDim.equals(lastDimension)) {
                lastDimension = curDim;
                // 切换维度清零机制：立即重置所有模块的显示和防抖状态
                HudRenderer.resetAllDisplayOnDimensionSwitch();
                resetAllDebounceState();

                // 判断新维度玩家区块是否已加载
                BlockPos dimPos = client.player.getBlockPos();
                boolean dimChunkLoaded = client.world.getChunkManager().isChunkLoaded(dimPos.getX() >> 4, dimPos.getZ() >> 4);
                if (dimChunkLoaded) {
                    // 区块已加载（如反复进入已加载区块的维度）：立即按原逻辑触发，群系维度同步
                    triggerDimensionSwitchDisplay(client, curDim);
                } else {
                    // 首次进入未加载区块：进入等待，等群系就绪后群系/维度一起播放
                    isDimensionWaitingForChunk = true;
                    dimensionChunkWaitTimer = DIMENSION_CHUNK_WAIT_TICKS;
                }
            }
        }

        // 等待区块加载期间：群系/维度都不触发，等区块就绪后一起显示
        if (isDimensionWaitingForChunk) {
            tickDimensionWaitForChunk(client);
            return;
        }

        // ========== 群系检测 ==========
        tickBiomeDetection(client);

        // ========== 维度检测 ==========
        tickDimensionDetection(client);
    }

    // ========== 群系检测逻辑 ==========
    private static void tickBiomeDetection(MinecraftClient client) {
        // 领域内：群系 HUD 让位给领域 HUD。
        // 非常驻群系在领域内不触发（仅更新 lastBiome 防止离开领域后误触发）；
        // 常驻群系仍由下方"常显模式"分支实时更新，与领域 HUD 同时显示。
        if (DomainHudManager.isInDomain() && !HudRenderer.isBiomeTextConstant()) {
            lastBiome = client.world.getRegistryManager()
                    .getOrThrow(RegistryKeys.BIOME)
                    .getId(client.world.getBiome(client.player.getBlockPos()).value());
            return;
        }

        // 首次进场：不再"进入世界几秒内不显示"。
        // 等地形（玩家所在区块）加载完成后，显示一次当前真实群系（含动画与音效）；
        // 区块未就绪时等待，杜绝读到默认"平原"群系误显示。
        if (isBiomeFirstLoad) {
            BlockPos firstPos = client.player.getBlockPos();
            if (!client.world.getChunkManager().isChunkLoaded(firstPos.getX() >> 4, firstPos.getZ() >> 4)) {
                if (!isBiomeWaitingForChunk) {
                    isBiomeWaitingForChunk = true;
                    biomeChunkWaitTimer = 100;
                }
                return;
            }
            isBiomeFirstLoad = false;
            isBiomeWaitingForChunk = false;
            biomeChunkWaitTimer = 0;
            Identifier firstBiome = client.world.getRegistryManager()
                    .getOrThrow(RegistryKeys.BIOME)
                    .getId(client.world.getBiome(firstPos).value());
            if (firstBiome == null) return;
            lastBiome = firstBiome;
            HudRenderer.showBiome(HudRenderer.getBiomeName(firstBiome), false);
            HudRenderer.showBiomeBackground(false);
            return;
        }

        BlockPos playerPos = client.player.getBlockPos();
        
        // 检查玩家所在区块是否已加载
        // 未加载的区块会返回默认的"平原"群系，导致误触发
        boolean chunkLoaded = client.world.getChunkManager().isChunkLoaded(playerPos.getX() >> 4, playerPos.getZ() >> 4);
        
        if (!chunkLoaded) {
            if (!isBiomeWaitingForChunk) {
                isBiomeWaitingForChunk = true;
                biomeChunkWaitTimer = 100;
            }
            return;
        }
        
        // 区块已加载，如果之前在等待，触发群系显示
        if (isBiomeWaitingForChunk) {
            isBiomeWaitingForChunk = false;
            biomeChunkWaitTimer = 0;
            
            Identifier currentBiome = client.world.getRegistryManager()
                    .getOrThrow(RegistryKeys.BIOME)
                    .getId(client.world.getBiome(playerPos).value());
            if (currentBiome == null) return;
            
            lastBiome = currentBiome;
            
            // 常显模式：实时显示当前群系
            if (HudRenderer.isBiomeTextConstant()) {
                HudRenderer.showBiome(HudRenderer.getBiomeName(currentBiome), false);
                HudRenderer.showBiomeBackground(false);
                return;
            }
            
            if (ModConfig.biomeDisplayConfig.cooldownEnabled) {
                HudRenderer.showBiome(HudRenderer.getBiomeName(currentBiome), false);
                HudRenderer.showBiomeBackground(false);
            } else {
                isBiomeQueueLocked = true;
                biomeFinalBiome = currentBiome;
                biomeDebounceTimer = BIOME_DEBOUNCE_DELAY;
                waitingForBiomeFinalHudComplete = false;
            }
            return;
        }

        // 获取当前群系
        Identifier currentBiome = client.world.getRegistryManager()
                .getOrThrow(RegistryKeys.BIOME)
                .getId(client.world.getBiome(playerPos).value());
        if (currentBiome == null) return;

        // 常显模式：实时更新文字，跳过显示延迟/冷却/防抖
        if (HudRenderer.isBiomeTextConstant()) {
            if (!currentBiome.equals(lastBiome)) {
                lastBiome = currentBiome;
                HudRenderer.showBiome(HudRenderer.getBiomeName(currentBiome), false);
                HudRenderer.showBiomeBackground(false);
            }
            return;
        }

        // 冷却模式
        if (ModConfig.biomeDisplayConfig.cooldownEnabled) {
            if (!currentBiome.equals(lastBiome)) {
                lastBiome = currentBiome;
                HudRenderer.showBiome(HudRenderer.getBiomeName(currentBiome), false);
                HudRenderer.showBiomeBackground(false);
            }
            return;
        }

        // 防抖模式：群系切换检测
        if (!currentBiome.equals(lastBiome)) {
            lastBiome = currentBiome;

            if (isBiomeQueueLocked) {
                biomeFinalBiome = currentBiome;
                biomeDebounceTimer = BIOME_DEBOUNCE_DELAY;
                return;
            }

            biomeSwitchCount++;
            biomeCheckTimer = BIOME_CHECK_WINDOW;

            if (biomeSwitchCount == BIOME_SWITCH_THRESHOLD) {
                isBiomeQueueLocked = true;
                biomeFinalBiome = currentBiome;
                biomeDebounceTimer = BIOME_DEBOUNCE_DELAY;
                waitingForBiomeFinalHudComplete = false;
                return;
            }

            HudRenderer.showBiome(HudRenderer.getBiomeName(currentBiome), false);
            HudRenderer.showBiomeBackground(false);
        }

        // 检测窗口计时
        if (biomeCheckTimer > 0) {
            biomeCheckTimer--;
        } else if (!isBiomeQueueLocked) {
            biomeSwitchCount = 0;
        }

        // 防抖逻辑
        if (isBiomeQueueLocked) {
            if (biomeDebounceTimer > 0) {
                biomeDebounceTimer--;
            }

            if (biomeDebounceTimer <= 0 && !waitingForBiomeFinalHudComplete) {
                if (biomeFinalBiome != null) {
                    HudRenderer.showBiomeFinalHud(HudRenderer.getBiomeName(biomeFinalBiome));
                    HudRenderer.showBiomeBackgroundFinalHud();
                    waitingForBiomeFinalHudComplete = true;
                }
            }
        }
    }

    // ========== 维度切换后等待区块加载（群系/维度同步显示） ==========
    private static void tickDimensionWaitForChunk(MinecraftClient client) {
        BlockPos pos = client.player.getBlockPos();
        boolean chunkLoaded = client.world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4);

        // 区块已加载 = 群系数据就绪，立即触发群系/维度同时显示（不强制等待）
        if (chunkLoaded) {
            isDimensionWaitingForChunk = false;
            dimensionChunkWaitTimer = 0;
            triggerDimensionSwitchDisplay(client, client.world.getRegistryKey().getValue());
            return;
        }

        // 超时保护：等待超过最大时限强制触发，避免维度显示一直卡住
        if (dimensionChunkWaitTimer > 0) {
            dimensionChunkWaitTimer--;
        } else {
            isDimensionWaitingForChunk = false;
            dimensionChunkWaitTimer = 0;
            triggerDimensionSwitchDisplay(client, client.world.getRegistryKey().getValue());
        }
    }

    // 触发维度切换显示（群系/维度以同一时刻为起点开始播放，各自按自己的延迟参数）
    private static void triggerDimensionSwitchDisplay(MinecraftClient client, Identifier currentDimension) {
        if (currentDimension == null) return;

        // 常显模式：实时更新维度，跳过防抖/冷却/延迟
        if (HudRenderer.isDimensionTextConstant()) {
            HudRenderer.showDimension(HudRenderer.getDimensionName(currentDimension), false);
            HudRenderer.showDimensionBackground(currentDimension.toString(), false);
            syncShowBiome(client);
            return;
        }

        // 冷却模式
        if (ModConfig.dimensionDisplayConfig.cooldownEnabled) {
            HudRenderer.showDimension(HudRenderer.getDimensionName(currentDimension), false);
            HudRenderer.showDimensionBackground(currentDimension.toString(), false);
            // 同步触发群系显示（此时区块已加载，读到正确群系）
            syncShowBiome(client);
            return;
        }

        // 防抖模式：维度切换检测
        if (isDimensionQueueLocked) {
            finalDimension = currentDimension;
            dimensionDebounceTimer = DIMENSION_DEBOUNCE_DELAY;
            return;
        }

        dimensionSwitchCount++;
        dimensionCheckTimer = DIMENSION_CHECK_WINDOW;

        if (dimensionSwitchCount == DIMENSION_SWITCH_THRESHOLD) {
            isDimensionQueueLocked = true;
            finalDimension = currentDimension;
            dimensionDebounceTimer = DIMENSION_DEBOUNCE_DELAY;
            waitingForDimensionFinalHudComplete = false;
            return;
        }

        HudRenderer.showDimension(HudRenderer.getDimensionName(currentDimension), false);
        HudRenderer.showDimensionBackground(currentDimension.toString(), false);

        // 同步触发群系显示，保证和维度同时开始
        syncShowBiome(client);
    }

    // 同步显示当前群系（读取正确群系并更新 lastBiome，防止群系自身检测重复触发）
    private static void syncShowBiome(MinecraftClient client) {
        Identifier currentBiome = client.world.getRegistryManager()
                .getOrThrow(RegistryKeys.BIOME)
                .getId(client.world.getBiome(client.player.getBlockPos()).value());
        if (currentBiome != null) {
            HudRenderer.showBiome(HudRenderer.getBiomeName(currentBiome), false);
            HudRenderer.showBiomeBackground(false);
            lastBiome = currentBiome;
        }
    }

    // ========== 维度检测逻辑 ==========
    private static void tickDimensionDetection(MinecraftClient client) {
        // 首次加载延迟（维度加载可能更慢，延迟稍长一点）
        if (isDimensionFirstLoad) {
            if (dimensionFirstLoadDelay > 0) {
                dimensionFirstLoadDelay--;
                return;
            }
            isDimensionFirstLoad = false;
            // 初始化首次维度，避免首次检测触发切换
            lastDimension = client.world.getRegistryKey().getValue();
            return;
        }

        // 维度变化检测与切换触发已移到 onClientTick / tickDimensionWaitForChunk 处理，
        // 这里只处理非切换状态的计时与防抖最终HUD

        // 检测窗口计时
        if (dimensionCheckTimer > 0) {
            dimensionCheckTimer--;
        } else if (!isDimensionQueueLocked) {
            dimensionSwitchCount = 0;
        }

        // 防抖逻辑（最终HUD）
        if (isDimensionQueueLocked) {
            if (dimensionDebounceTimer > 0) {
                dimensionDebounceTimer--;
            }

            if (dimensionDebounceTimer <= 0 && !waitingForDimensionFinalHudComplete) {
                if (finalDimension != null) {
                    HudRenderer.showDimensionFinalHud(HudRenderer.getDimensionName(finalDimension));
                    HudRenderer.showDimensionBackgroundFinalHud(finalDimension.toString());
                    waitingForDimensionFinalHudComplete = true;

                    // 同步显示最终群系，保证和维度同时开始
                    syncShowBiome(client);
                }
            }
        }
    }

    // 重置所有防抖状态
    public static void resetAllDebounceState() {
        // 群系
        isBiomeQueueLocked = false;
        waitingForBiomeFinalHudComplete = false;
        biomeFinalBiome = null;
        biomeSwitchCount = 0;
        biomeDebounceTimer = 0;

        // 维度
        isDimensionQueueLocked = false;
        waitingForDimensionFinalHudComplete = false;
        finalDimension = null;
        dimensionSwitchCount = 0;
        dimensionDebounceTimer = 0;
    }

    // 兼容原有方法
    public static void resetDebounceState() {
        resetAllDebounceState();
    }

    /** 仅解除群系防抖锁状态（进入领域时群系 HUD 让位，调用方先清空 HudRenderer 群系队列再调本方法）。 */
    public static void resetBiomeDebounceState() {
        isBiomeQueueLocked = false;
        waitingForBiomeFinalHudComplete = false;
        biomeFinalBiome = null;
        biomeSwitchCount = 0;
        biomeDebounceTimer = 0;
    }
}

