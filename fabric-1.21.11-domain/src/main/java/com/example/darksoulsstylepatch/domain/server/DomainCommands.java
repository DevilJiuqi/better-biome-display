package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.network.DomainNetwork;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 领域系统指令（规格十）：
 * /domain share &lt;所属玩家&gt; &lt;领域名&gt; &lt;给予权限玩家&gt;   —— 创建者分享编辑权
 * /domain unshare &lt;所属玩家&gt; &lt;领域名&gt; &lt;给予权限玩家&gt;  —— 创建者撤销分享
 * /domain shares &lt;所属玩家&gt; &lt;领域名&gt;                  —— 创建者查看该领域被分享给哪些玩家
 *
 * 参数说明：
 * - 玩家名/领域名支持中文；领域名若含空格，Tab 补全会自动输出带英文引号的完整名（如 "家 大"），
 *   选中后即可回车；手输时含空格的领域名必须自己加英文引号（MC 命令语法要求）。
 * - 领域名可重复：补全会给出"家、家2、家3…"（与参数切换表显示规则一致，数字从 2 起）。
 *   输入带数字后缀的名字可精确指认该重复名中的第几个（跨维度同名也不再一刀切报歧义）。
 */
public final class DomainCommands {

    private DomainCommands() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(CommandManager.literal("domain")
                        // 分享/撤销：领域固定为"执行者自己创建的"，不再需要输入领域主人
                        .then(CommandManager.literal("share")
                                .then(CommandManager.argument("domainName", StringArgumentType.string())
                                        .suggests(domainNameSuggestions())
                                        .then(CommandManager.argument("target", StringArgumentType.string())
                                                .suggests(onlinePlayerSuggestions())
                                                .executes(ctx -> executeShare(ctx, false)))))
                        .then(CommandManager.literal("unshare")
                                .then(CommandManager.argument("domainName", StringArgumentType.string())
                                        .suggests(domainNameSuggestions())
                                        .then(CommandManager.argument("target", StringArgumentType.string())
                                                .suggests(grantedPlayerSuggestions())
                                                .executes(ctx -> executeShare(ctx, true)))))
                        .then(CommandManager.literal("shares")
                                .then(CommandManager.argument("domainName", StringArgumentType.string())
                                        .suggests(domainNameSuggestions())
                                        .executes(ctx -> executeShares(ctx))))
                        // 转让所有权：/domain transfer <领域名> <玩家> 发起；对方用 accept / deny 响应
                        .then(CommandManager.literal("transfer")
                                .then(CommandManager.argument("domainName", StringArgumentType.string())
                                        .suggests(domainNameSuggestions())
                                        .then(CommandManager.argument("target", StringArgumentType.string())
                                                .suggests(onlinePlayerSuggestions())
                                                .executes(DomainCommands::executeTransfer)))
                                .then(CommandManager.literal("accept")
                                        .executes(ctx -> executeTransferRespond(ctx, true)))
                                .then(CommandManager.literal("deny")
                                        .executes(ctx -> executeTransferRespond(ctx, false))))
                        // 限制模式（服务器治理开关，仅 op 2 级以上/控制台）：/domain restrict on|off|reload|status|help
                        .then(CommandManager.literal("restrict")
                                .requires(DomainCommands::hasModeratorPermission)
                                // 不带子命令 → 直接显示说明（方便服主忘了怎么写）
                                .executes(ctx -> executeRestrict(ctx, "help"))
                                .then(CommandManager.literal("on").executes(ctx -> executeRestrict(ctx, "on")))
                                .then(CommandManager.literal("off").executes(ctx -> executeRestrict(ctx, "off")))
                                .then(CommandManager.literal("reload").executes(ctx -> executeRestrict(ctx, "reload")))
                                .then(CommandManager.literal("status").executes(ctx -> executeRestrict(ctx, "status")))
                                .then(CommandManager.literal("help").executes(ctx -> executeRestrict(ctx, "help"))))
                        // 按"你站的这个位置"打开该领域的参数设置界面（领域多/重名也不会开错）：
                        // /domain settings —— **仅单人（集成服务端）或 op ≥2 可用**
                        .then(CommandManager.literal("settings")
                                .requires(DomainCommands::canOpenSettingsHere)
                                .executes(DomainCommands::executeOpenSettings))));
    }

    /**
     * `/domain settings` 的权限校验：**单机（集成服务端）或 op 权限 ≥ 2** ✔
     * （多人里普通玩家不给用 —— 免得打开一个自己没权限保存的界面 ✗）
     */
    private static boolean canOpenSettingsHere(ServerCommandSource source) {
        try {
            if (source.getServer() != null && source.getServer().isSingleplayer()) return true;
        } catch (Exception ignored) {
        }
        return hasModeratorPermission(source);
    }

    /** `/domain settings`：按玩家**当前站位**找所处领域 → 通知该玩家的客户端打开其参数设置界面。 */
    private static int executeOpenSettings(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx) {
        ServerCommandSource source = ctx.getSource();
        if (!source.isExecutedByPlayer()) {
            source.sendError(Text.literal("该指令只能由玩家执行"));
            return 0;
        }
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) return 0;
        ServerWorld world = player.getEntityWorld();
        net.minecraft.util.math.BlockPos pos = player.getBlockPos();
        Domain found = null;
        for (Domain d : DomainService.getStorage(world).getAll()) {
            if (d == null || d.shape == null) continue;
            if (d.shape.contains(pos.getX(), pos.getY(), pos.getZ())) {
                found = d;
                break;
            }
        }
        if (found == null) {
            source.sendError(Text.literal("你当前不在任何领域内"));
            return 0;
        }
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                new com.example.darksoulsstylepatch.domain.network.DomainPayloads.OpenDomainSettingsPayload(found.id));
        String name = (found.name == null || found.name.isEmpty()) ? "(未命名)" : found.name;
        source.sendFeedback(() -> Text.literal("已打开领域设置界面：" + name), false);
        return 1;
    }

    /**
     * 限制模式指令的权限校验：控制台放行；玩家需 op 权限等级 ≥ 2（MODERATORS）。
     * 1.21.11 权限系统改版（ServerCommandSource 不再有 hasPermissionLevel），改用
     * MinecraftServer.getPermissionLevel(PlayerConfigEntry) 判断。
     */
    private static boolean hasModeratorPermission(ServerCommandSource source) {
        if (!source.isExecutedByPlayer()) return true; // 控制台/Rcon：放行
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) return false;
        try {
            net.minecraft.command.permission.LeveledPermissionPredicate lvl = source.getServer().getPermissionLevel(
                    new net.minecraft.server.PlayerConfigEntry(player.getGameProfile()));
            if (lvl == null) return false;
            net.minecraft.command.permission.PermissionLevel pl = lvl.getLevel();
            return pl != null && pl.isAtLeast(net.minecraft.command.permission.PermissionLevel.MODERATORS);
        } catch (Exception e) {
            return false;
        }
    }

    // ========== Tab 补全 ==========

    /** 玩家名补全：在线玩家 + 能解析出名字的领域 owner（离线乱码 UUID 不出现在建议里）。 */
    private static SuggestionProvider<ServerCommandSource> playerSuggestions() {
        return (ctx, builder) -> {
            MinecraftServer server = ctx.getSource().getServer();
            TreeSet<String> names = new TreeSet<>();
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                names.add(p.getGameProfile().name());
            }
            for (ServerWorld w : server.getWorlds()) {
                for (Domain d : DomainService.getStorage(w).getAll()) {
                    if (d == null || d.owner == null) continue;
                    // 仅在能解析成真实玩家名时才加入建议；无法解析的（如历史离线玩家）跳过，避免出现乱码 UUID
                    if (!isNameResolvable(server, d.owner)) continue;
                    String n = resolvePlayerName(server, d.owner);
                    if (n != null && !n.isEmpty()) names.add(n);
                }
            }
            for (String n : names) {
                suggestWithQuoting(builder, n);
            }
            return builder.buildFuture();
        };
    }

    /** 该 UUID 是否对应某个能解析出名字的玩家（在线或 profileResolver 可查）。 */
    private static boolean isNameResolvable(MinecraftServer server, UUID uuid) {
        if (uuid == null) return false;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p.getUuid().equals(uuid)) return true;
        }
        try {
            return server.getApiServices().profileResolver().getProfileById(uuid).isPresent();
        } catch (Exception e) {
            return false;
        }
    }

    /** 领域名补全：输入 owner 后，补全该 owner 名下所有领域名（同名给数字后缀；跨维度合并排序）。 */
    /** 在线玩家（share 用：分享必须对方在线）。 */
    private static SuggestionProvider<ServerCommandSource> onlinePlayerSuggestions() {
        return (ctx, builder) -> {
            MinecraftServer server = ctx.getSource().getServer();
            TreeSet<String> names = new TreeSet<>();
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                names.add(p.getGameProfile().name());
            }
            for (String n : names) {
                suggestWithQuoting(builder, n);
            }
            return builder.buildFuture();
        };
    }

    /** 已被执行者授权过编辑权限的玩家（unshare 用；离线玩家也列出来）。 */
    private static SuggestionProvider<ServerCommandSource> grantedPlayerSuggestions() {
        return (ctx, builder) -> {
            MinecraftServer server = ctx.getSource().getServer();
            UUID me = null;
            try {
                if (ctx.getSource().getEntity() instanceof ServerPlayerEntity p) me = p.getUuid();
            } catch (Exception ignored) {
            }
            TreeSet<String> names = new TreeSet<>();
            if (me != null) {
                // 先把自己放进去：unshare"别人创建但我有权限"的领域时，玩家栏就是自己
                String myName = resolvePlayerName(server, me);
                if (myName != null && !myName.isEmpty()) names.add(myName);
                ServerWorld curWorld = null;
                try {
                    if (ctx.getSource().getPlayer() != null) {
                        curWorld = ctx.getSource().getPlayer().getEntityWorld();
                    }
                } catch (Exception ignored) {
                }
                if (curWorld != null) {
                    for (Domain d : DomainService.getStorage(curWorld).getAll()) {
                        if (d == null || d.owner == null || !d.owner.equals(me)) continue;
                        if (d.grantedPlayers == null) continue;
                        for (UUID g : d.grantedPlayers) {
                            String n = resolvePlayerName(server, g);
                            if (n != null && !n.isEmpty()) names.add(n);
                        }
                    }
                }
            }
            for (String n : names) {
                suggestWithQuoting(builder, n);
            }
            return builder.buildFuture();
        };
    }

    private static SuggestionProvider<ServerCommandSource> domainNameSuggestions() {
        return (ctx, builder) -> {
            MinecraftServer server = ctx.getSource().getServer();
            // 只列出执行者自己创建的领域（不再按 owner 参数过滤）
            UUID ownerId = null;
            try {
                if (ctx.getSource().getEntity() instanceof ServerPlayerEntity p) ownerId = p.getUuid();
            } catch (Exception ignored) {
            }
            // 只列玩家当前维度里、自己创建的领域
            ServerWorld curWorld = null;
            try {
                if (ctx.getSource().getPlayer() != null) {
                    curWorld = ctx.getSource().getPlayer().getEntityWorld();
                }
            } catch (Exception ignored) {
            }
            if (ownerId != null && curWorld != null) {
                // 按"归属"分组：owner → (领域名 → 该名下的领域列表)
                java.util.Map<UUID, java.util.Map<String, List<Domain>>> byOwner = new java.util.LinkedHashMap<>();
                for (Domain d : DomainService.getStorage(curWorld).getAll()) {
                    if (d == null || d.owner == null) continue;
                    // 自己创建的 + 授权给我的（后者用于 /domain unshare 退出该领域）
                    boolean owned = d.owner.equals(ownerId);
                    boolean granted = d.grantedPlayers != null && d.grantedPlayers.contains(ownerId);
                    if (!owned && !granted) continue;
                    if (d.name == null || d.name.isEmpty()) continue;
                    byOwner.computeIfAbsent(d.owner, k -> new TreeMap<>())
                            .computeIfAbsent(d.name, k -> new ArrayList<>()).add(d);
                }

                // 自己的排最前（直接回车就命中自己的），别人的按归属名排在后面
                List<UUID> owners = new ArrayList<>(byOwner.keySet());
                final UUID myId = ownerId;
                owners.sort(Comparator.comparing(o -> !o.equals(myId)));

                for (UUID owner : owners) {
                    boolean mine = owner.equals(myId);
                    String ownerName = "";
                    if (!mine) {
                        ownerName = resolvePlayerName(server, owner);
                        if (ownerName == null || ownerName.isEmpty()) ownerName = "未知";
                    }
                    for (java.util.Map.Entry<String, List<Domain>> e : byOwner.get(owner).entrySet()) {
                        List<Domain> group = e.getValue();
                        group.sort(Comparator.comparingLong(d -> d.createdAt));
                        String base = e.getKey();
                        for (int i = 0; i < group.size(); i++) {
                            // 同名第 k 个用括号编号：名、名(2)、名(3)…
                            String label = (i == 0) ? base : base + "(" + (i + 1) + ")";
                            // 别人的领域带归属后缀：名@主人
                            String full = mine ? label : label + "@" + ownerName;
                            String tip = mine ? "★ 你创建的" : "☆ 由 " + ownerName + " 分享给你";
                            suggestDomainNameQuoted(builder, full, tip);
                        }
                    }
                }
            }
            return builder.buildFuture();
        };
    }

    /** 领域名补全：无论是否含中文/空格，一律输出带英文引号的完整名（仅引号包裹，无尾随空格）。 */
    private static void suggestDomainNameQuoted(com.mojang.brigadier.suggestion.SuggestionsBuilder builder, String s) {
        suggestDomainNameQuoted(builder, s, null);
    }

    /** 带悬浮提示的领域名补全（提示用于标明"你的 / 谁分享的"）。 */
    private static void suggestDomainNameQuoted(com.mojang.brigadier.suggestion.SuggestionsBuilder builder,
                                                String s, String tooltip) {
        if (s == null || s.isEmpty()) return;
        String quoted = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        if (tooltip == null || tooltip.isEmpty()) {
            builder.suggest(quoted);
        } else {
            builder.suggest(quoted, net.minecraft.text.Text.literal(tooltip));
        }
    }

    /** 玩家名补全：仅当含空格等特殊字符时才加引号（玩家名一般不含空格）。 */
    private static void suggestWithQuoting(com.mojang.brigadier.suggestion.SuggestionsBuilder builder, String s) {
        if (s == null || s.isEmpty()) return;
        if (needsQuoting(s)) {
            builder.suggest("\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"");
        } else {
            builder.suggest(s);
        }
    }

    private static boolean needsQuoting(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || !(Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '-' || c == '/')) {
                return true;
            }
        }
        return false;
    }

    // ========== 转让 ==========

    /** `/domain transfer <领域名> <玩家>`：发起转让（仅创建者可发起，目标必须在线）。 */
    private static int executeTransfer(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx) {
        ServerCommandSource source = ctx.getSource();
        MinecraftServer server = source.getServer();
        if (!(source.getEntity() instanceof ServerPlayerEntity requester)) {
            source.sendError(Text.translatable("domain.command.error.need_player"));
            return 0;
        }
        String domainArg = StringArgumentType.getString(ctx, "domainName");
        String targetName = StringArgumentType.getString(ctx, "target");
        UUID me = requester.getUuid();
        String myName = requester.getGameProfile().name();

        ServerPlayerEntity targetPlayer = server.getPlayerManager().getPlayer(targetName);
        if (targetPlayer == null) {
            source.sendError(Text.translatable("domain.command.error.target_offline", targetName));
            return 0;
        }
        if (targetPlayer.getUuid().equals(me)) {
            source.sendError(Text.translatable("domain.command.error.transfer_to_self"));
            return 0;
        }

        Object[] found = resolveDomain(server, requester.getEntityWorld(), me, myName, domainArg, source, false);
        if (found == null) return 0;
        Domain domain = (Domain) found[0];

        if (domain.owner == null || !domain.owner.equals(me)) {
            source.sendError(Text.translatable("domain.command.error.not_owner"));
            return 0;
        }

        DomainTransferManager.put(new DomainTransferManager.Request(
                domain.id, domain.name, me, myName,
                targetPlayer.getUuid(), targetPlayer.getGameProfile().name(),
                System.currentTimeMillis() + DomainTransferManager.TIMEOUT_MS));

        String targetDisplay = targetPlayer.getGameProfile().name();
        source.sendFeedback(() -> Text.translatable("domain.command.transfer.sent",
                domain.name, targetDisplay), false);

        // 给目标发提示 + 可点击的接受/拒绝
        targetPlayer.sendMessage(Text.translatable("domain.command.transfer.notify", myName, domain.name), false);
        targetPlayer.sendMessage(Text.literal("   ")
                .append(clickableButton("[接受]", "/domain transfer accept", net.minecraft.util.Formatting.GREEN))
                .append(Text.literal("     "))
                .append(clickableButton("[拒绝]", "/domain transfer deny", net.minecraft.util.Formatting.RED)), false);

        com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 转让请求: 领域=" + domain.name
                + " 从=" + myName + " 到=" + targetDisplay
                + " 有效期=" + (DomainTransferManager.TIMEOUT_MS / 1000) + "秒");
        return 1;
    }

    /** 可点击的聊天按钮（点击执行指定指令）。 */
    private static Text clickableButton(String label, String command, net.minecraft.util.Formatting color) {
        return Text.literal(label).styled(style -> style
                .withColor(color)
                .withClickEvent(new net.minecraft.text.ClickEvent.RunCommand(command))
                .withHoverEvent(new net.minecraft.text.HoverEvent.ShowText(Text.literal(command))));
    }

    /** `/domain transfer accept|deny`：响应自己收到的转让请求。 */
    private static int executeTransferRespond(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx,
                                              boolean accept) {
        ServerCommandSource source = ctx.getSource();
        MinecraftServer server = source.getServer();
        if (!(source.getEntity() instanceof ServerPlayerEntity me)) {
            source.sendError(Text.translatable("domain.command.error.need_player"));
            return 0;
        }
        DomainTransferManager.Request req = DomainTransferManager.get(me.getUuid());
        if (req == null) {
            source.sendError(Text.translatable("domain.command.error.no_transfer"));
            return 0;
        }
        DomainTransferManager.remove(me.getUuid());

        ServerPlayerEntity from = server.getPlayerManager().getPlayer(req.fromId);
        String myName = me.getGameProfile().name();

        if (!accept) {
            source.sendFeedback(() -> Text.translatable("domain.command.transfer.denied_self", req.domainName), false);
            if (from != null) {
                from.sendMessage(Text.translatable("domain.command.transfer.denied", myName, req.domainName), false);
            }
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 转让被拒绝: 领域=" + req.domainName
                    + " 目标=" + myName);
            return 1;
        }

        // 领域可能在这 5 分钟里被删掉或再次转让 → 重新校验
        Domain domain = null;
        ServerWorld domainWorld = null;
        for (ServerWorld w : server.getWorlds()) {
            Domain d = DomainService.getStorage(w).get(req.domainId);
            if (d != null) {
                domain = d;
                domainWorld = w;
                break;
            }
        }
        if (domain == null) {
            source.sendError(Text.translatable("domain.command.error.transfer_gone", req.domainName));
            return 0;
        }
        if (domain.owner == null || !domain.owner.equals(req.fromId)) {
            source.sendError(Text.translatable("domain.command.error.transfer_revoked"));
            return 0;
        }

        DomainService.transferOwnership(domainWorld, domain, req.toId);
        // 只推给范围内的玩家（归属变了但渲染参数没变 → 发摘要）
        DomainNetwork.pushDomainChange(domainWorld, domain, false);

        final String finalName = domain.name;
        source.sendFeedback(() -> Text.translatable("domain.command.transfer.accepted_self", finalName, req.fromName), false);
        if (from != null) {
            from.sendMessage(Text.translatable("domain.command.transfer.accepted", myName, finalName), false);
        }
        com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 转让完成: 领域=" + finalName
                + " 新主人=" + myName + " 原主人=" + req.fromName);
        return 1;
    }

    // ========== 执行 ==========

    /** 分享/撤销共用执行体。 */
    private static int executeShare(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx, boolean unshare) {
        ServerCommandSource source = ctx.getSource();
        MinecraftServer server = source.getServer();
        Entity entity = source.getEntity();
        if (!(entity instanceof ServerPlayerEntity requester)) {
            source.sendError(Text.translatable("domain.command.error.need_player"));
            return 0;
        }

        String domainArg = StringArgumentType.getString(ctx, "domainName");
        String targetName = StringArgumentType.getString(ctx, "target");

        UUID me = requester.getUuid();
        String myName = requester.getGameProfile().name();
        com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 指令 "
                + (unshare ? "unshare" : "share")
                + ": 执行者=" + myName + " 领域参数=" + domainArg + " 目标参数=" + targetName);

        // unshare 时允许选中"别人创建、但授权给我的领域"（用于退出该领域）
        Object[] found = resolveDomain(server, requester.getEntityWorld(), me, myName, domainArg, source, unshare);
        if (found == null) return 0;
        Domain domain = (Domain) found[0];
        ServerWorld world = (ServerWorld) found[1];
        com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 领域解析成功: name="
                + domain.name + " id=" + domain.id + " updatedAt=" + domain.updatedAt
                + " 已授权=" + (domain.grantedPlayers == null ? "[]" : domain.grantedPlayers.toString())
                + " 我是创建者=" + (domain.owner != null && domain.owner.equals(me)));

        boolean isOwner = domain.owner != null && domain.owner.equals(me);

        // 分享只能由创建者操作；撤销由创建者操作，或被授权者"退出"自己
        if (!isOwner && !unshare) {
            source.sendError(Text.translatable("domain.command.error.not_owner"));
            return 0;
        }

        UUID targetId;
        String effectiveTarget = targetName;
        if (unshare && !isOwner) {
            // 别人创建的领域：只能删除自己的权限（退出该领域）
            if (targetName != null && !targetName.isEmpty() && !targetName.equalsIgnoreCase(myName)) {
                source.sendError(Text.translatable("domain.command.error.only_self_unshare", myName));
                return 0;
            }
            targetId = me;
            effectiveTarget = myName;
        } else if (unshare) {
            // 自己创建的领域：可以撤销任意被授权者（含离线）
            targetId = resolvePlayerUuid(server, targetName);
        } else {
            // 分享：目标必须在线
            ServerPlayerEntity online = server.getPlayerManager().getPlayer(targetName);
            targetId = online != null ? online.getUuid() : null;
            if (targetId == null) {
                source.sendError(Text.translatable("domain.command.error.target_offline", targetName));
                return 0;
            }
        }
        if (targetId == null) {
            source.sendError(Text.translatable("domain.command.error.player_not_found", targetName));
            return 0;
        }

        // 目标玩家 = 创建者自己：分享/撤销都无意义（创建者天然拥有全部权限）
        if (targetId.equals(domain.owner)) {
            source.sendError(Text.translatable(unshare
                    ? "domain.command.error.cannot_revoke_owner"
                    : "domain.command.error.share_to_owner"));
            return 0;
        }

        boolean already = domain.grantedPlayers != null && domain.grantedPlayers.contains(targetId);
        if (!unshare && already) {
            // 重复分享
            source.sendError(Text.translatable("domain.command.error.already_granted", effectiveTarget));
            return 0;
        }
        if (unshare && !already) {
            // 撤销一个从未被授权的玩家（此前会假成功）
            source.sendError(Text.translatable("domain.command.error.not_granted", effectiveTarget));
            return 0;
        }

        boolean ok = unshare
                ? DomainService.revokeShare(world, domain, targetId)
                : DomainService.grantShare(world, domain, targetId);
        if (!ok) {
            source.sendError(Text.translatable("domain.command.error.not_found", domainArg, myName));
            return 0;
        }

        // 授权时记住名字：之后这个玩家即使长期离线，也还能被列出和撤销
        if (!unshare) {
            DomainGrantNames.remember(targetId, effectiveTarget);
        }

        // 权限变更：只推给范围内的玩家（渲染参数没变 → 发摘要）
        DomainNetwork.pushDomainChange(world, domain, false);
        // 分享后，被授权者需要立刻知道该领域当前是否被锁（否则要等他重进才看到）
        if (!unshare && domain.editingBy != null) {
            ServerPlayerEntity targetPlayer = server.getPlayerManager().getPlayer(effectiveTarget);
            if (targetPlayer != null) {
                DomainNetwork.pushLockStateTo(world, domain, targetPlayer);
            }
        }
        final String targetLabel = effectiveTarget;
        source.sendFeedback(() -> Text.translatable(unshare
                        ? "domain.command.unshare.success"
                        : "domain.command.share.success",
                domain.name, targetLabel), false);
        return 1;
    }

    /** 查看某领域当前的授权玩家（仅创建者）。 */
    private static int executeShares(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx) {
        ServerCommandSource source = ctx.getSource();
        MinecraftServer server = source.getServer();
        Entity entity = source.getEntity();
        if (!(entity instanceof ServerPlayerEntity requester)) {
            source.sendError(Text.translatable("domain.command.error.need_player"));
            return 0;
        }

        String domainArg = StringArgumentType.getString(ctx, "domainName");

        // 领域范围固定为执行者自己创建的
        UUID ownerId = requester.getUuid();
        String ownerName = requester.getGameProfile().name();

        Object[] found = resolveDomain(server, requester.getEntityWorld(), ownerId, ownerName, domainArg, source);
        if (found == null) return 0;
        Domain target = (Domain) found[0];

        if (target.owner == null || !target.owner.equals(requester.getUuid())) {
            source.sendError(Text.translatable("domain.command.error.not_owner"));
            return 0;
        }

        source.sendFeedback(() -> Text.translatable("domain.command.shares.title", target.name, ownerName), false);
        if (target.grantedPlayers == null || target.grantedPlayers.isEmpty()) {
            source.sendFeedback(() -> Text.translatable("domain.command.shares.empty"), false);
            return 1;
        }
        for (UUID g : target.grantedPlayers) {
            String name = resolvePlayerName(server, g);
            // 解析不出名字（离线/已改名查不到）时兜底显示 UUID，避免 null
            source.sendFeedback(() -> Text.translatable("domain.command.shares.line",
                    name != null && !name.isEmpty() ? name : g.toString()), false);
        }
        return 1;
    }

    /**
     * 限制模式开关（服务器治理，op 2 级以上/控制台）：
     * on  —— 开启：拒绝玩家上传自定义文件；清除服务器上旧的玩家上传文件（含玩家上传字体生成的贴图）；广播通知
     * off —— 关闭：恢复自由模式（server_lib 保留不清）
     * reload —— 重读 server-config.json（配额/开关立刻生效）+ 强制重扫资源库 server_lib
     * status —— 查看当前状态
     * help —— 显示完整说明
     */
    private static int executeRestrict(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx, String action) {
        ServerCommandSource source = ctx.getSource();
        MinecraftServer server = source.getServer();

        switch (action) {
            case "on": {
                boolean changed = !com.example.darksoulsstylepatch.domain.server.DomainServerConfig.isRestrictMode();
                com.example.darksoulsstylepatch.domain.server.DomainServerConfig.setRestrictMode(true);
                // 开启瞬间：清除服务器上旧的玩家上传文件（字体/背景/音效 + 玩家上传字体光栅化生成的贴图 fonts/*.png）
                int cleared = 0;
                for (ServerWorld w : server.getWorlds()) {
                    cleared += com.example.darksoulsstylepatch.domain.server.DomainResourceStore.clearAllPlayerUploads(w);
                }
                String clearedMsg = cleared > 0 ? "（已清除 " + cleared + " 个旧的玩家上传文件与贴图）" : "";
                source.sendFeedback(() -> Text.literal("[领域限制模式] 已开启。玩家将无法上传自定义字体/背景/音效；"
                        + "服务器资源库 server_lib 与领域数据不受影响。输入 /domain restrict help 看完整说明。" + clearedMsg), true);
                // 广播给所有在线玩家
                server.getPlayerManager().broadcast(Text.translatable("domain.command.restrict.broadcast_on"), false);
                com.example.darksoulsstylepatch.domain.network.DomainNetwork.broadcastRestrictStatus(server);
                return 1;
            }
            case "off": {
                com.example.darksoulsstylepatch.domain.server.DomainServerConfig.setRestrictMode(false);
                source.sendFeedback(() -> Text.literal("[领域限制模式] 已关闭，恢复自由模式（玩家可上传自定义文件）。"), true);
                server.getPlayerManager().broadcast(Text.translatable("domain.command.restrict.broadcast_off"), false);
                com.example.darksoulsstylepatch.domain.network.DomainNetwork.broadcastRestrictStatus(server);
                return 1;
            }
            case "reload": {
                // 先重读 server-config.json（服主手改的配额/开关立即生效），再重扫资源库
                com.example.darksoulsstylepatch.domain.server.DomainServerConfig.reload();
                com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.reload();
                source.sendFeedback(() -> Text.literal("[领域资源库/配置] 已重新读取 server-config.json（配额/开关生效）并重扫 server_lib。客户端将自动刷新清单（在领域内的玩家无需重进）。"), true);
                // 让客户端知道"资源库可能变了"：客户端收到后会刷新当前领域引用的清单，
                // 同名文件被替换时旧缓存自动失效并重新下载 → 显示新文件效果
                com.example.darksoulsstylepatch.domain.network.DomainNetwork.broadcastRestrictStatus(server);
                return 1;
            }
            case "status": {
                boolean on = com.example.darksoulsstylepatch.domain.server.DomainServerConfig.isRestrictMode();
                source.sendFeedback(() -> Text.literal("[领域限制模式] 当前状态："
                        + (on ? "已开启（限制模式）" : "已关闭（自由模式）")), false);
                return 1;
            }
            case "help":
            default: {
                sendRestrictHelp(source);
                return 1;
            }
        }
    }

    /** /domain restrict 的说明（help 子命令 / 不带子命令时显示）：口语化，少用术语、不写文件夹路径。 */
    private static void sendRestrictHelp(ServerCommandSource source) {
        boolean on = com.example.darksoulsstylepatch.domain.server.DomainServerConfig.isRestrictMode();
        source.sendFeedback(() -> Text.literal("===== 领域限制模式（当前：" + (on ? "已开启" : "已关闭") + "）====="), false);
        source.sendFeedback(() -> Text.literal("这是给服主用的一个开关：打开后，玩家不能把自己的字体、图片、音效传到服务器上，"
                + "服务器上只留服主自己准备好的那一套（就是大家在\"资源库\"里看到的东西）。"), false);
        source.sendFeedback(() -> Text.literal("怎么写：/domain restrict 后面跟一个词；什么都不跟就会出现这段说明。"), false);
        source.sendFeedback(() -> Text.literal("  on     打开限制模式。会顺便把服务器上以前玩家传过的文件清掉，并提醒所有在线玩家。"), false);
        source.sendFeedback(() -> Text.literal("  off    关掉限制模式，回到自由模式（玩家又能传自己的文件）。服主准备好的资源库不会被删。"), false);
        source.sendFeedback(() -> Text.literal("  reload 让服务器重新看一遍设置和资源库。你自己改过设置、或者往资源库里加/换了文件之后，用它就行，不用重启服务器。"), false);
        source.sendFeedback(() -> Text.literal("  status 看一眼现在是开着还是关着。"), false);
        source.sendFeedback(() -> Text.literal("  help   显示这段说明。"), false);
        source.sendFeedback(() -> Text.literal("几点注意："), false);
        source.sendFeedback(() -> Text.literal("  1. 这条命令要管理员权限（游戏里的管理员，或服务器控制台）才能用。"), false);
        source.sendFeedback(() -> Text.literal("  2. 打开限制模式后，玩家自己电脑上的文件还是能选、能用，但只有他自己看得到；"
                + "想让所有人看到一样的效果，就把文件放进资源库，大家从带★的那一栏里选。"), false);
        source.sendFeedback(() -> Text.literal("  3. 每个人能传多少东西可以自己调：默认一共 50MB、最多 24 个文件"
                + "（字体 30MB/4 个、背景 10MB/10 个、音效 10MB/10 个），单个最大 20MB；"
                + "单个 20MB 是硬上限，调得再大也不会生效。"), false);
        source.sendFeedback(() -> Text.literal("  4. 玩家第一次进限制模式的服务器时，游戏会自动清掉他之前在这个服务器下载的\"非资源库\"文件；"
                + "关掉再打开限制模式，会再清一次。"), false);
        source.sendFeedback(() -> Text.literal("  5. 关掉限制模式后，选文件的下拉框里就只剩自己的文件了（资源库那一栏只在限制模式里出现）。"), false);
        source.sendFeedback(() -> Text.literal("提示7：限制模式下玩家仍可选用自己本地的自定义文件，但只有他自己看得到"
                + "（其他玩家需要把同名文件放进自己的文件夹才能看到同样的效果）。"), false);
    }

    /**
     * 解析"领域名（可带数字后缀）"为该玩家名下的唯一领域。
     * 后缀规则与参数切换表一致：同名第 1 个写纯名，第 k(k≥2) 个写"名+k"。
     * 因此纯名始终对应同名中的第 1 个（最早创建）→ 直接使用；带后缀 → 按序号精确定位第 k 个。
     */
    private static Object[] resolveDomain(MinecraftServer server, ServerWorld world, UUID ownerId, String ownerName,
                                          String domainArg, ServerCommandSource source) {
        return resolveDomain(server, world, ownerId, ownerName, domainArg, source, false);
    }

    /**
     * @param includeGranted true 时同时匹配"别人创建但授权给我的领域"（unshare 退出用）
     */
    private static Object[] resolveDomain(MinecraftServer server, ServerWorld world, UUID ownerId, String ownerName,
                                          String domainArg, ServerCommandSource source, boolean includeGranted) {
        // 只查玩家当前所在维度：不同维度的同名领域互不干扰，也不能跨维度操作
        if (world == null) {
            source.sendError(Text.translatable("domain.command.error.not_found", domainArg, ownerName));
            return null;
        }
        String original = domainArg == null ? "" : domainArg;
        String pure = original;
        Integer index = null;
        String ownerFilterName = null;

        // ① "名字@主人"：补全里"别人分享给我的领域"用这个写法，避免和同名领域混淆
        int at = pure.lastIndexOf('@');
        if (at > 0 && at < pure.length() - 1) {
            ownerFilterName = pure.substring(at + 1);
            pure = pure.substring(0, at);
        }

        // ② "名字(k)"：同名第 k 个（k≥2），与补全显示一致
        if (pure.endsWith(")")) {
            int open = pure.lastIndexOf('(');
            if (open > 0) {
                String digits = pure.substring(open + 1, pure.length() - 1);
                try {
                    int k = Integer.parseInt(digits.trim());
                    if (k >= 2) {
                        index = k;
                        pure = pure.substring(0, open);
                    }
                } catch (Exception ignored) {
                }
            }
        }

        // ③ 先按**完整原字符串**精确匹配：领域真名可能就叫 "测试@A" 或 "测试(2)"，真名优先
        List<Object[]> exact = new ArrayList<>();
        for (Domain d : DomainService.getStorage(world).getAll()) {
            if (d == null || d.owner == null) continue;
            boolean owned = d.owner.equals(ownerId);
            boolean granted = includeGranted && d.grantedPlayers != null && d.grantedPlayers.contains(ownerId);
            if ((owned || granted) && original.equals(d.name)) {
                exact.add(new Object[]{d, world});
            }
        }
        if (!exact.isEmpty()) {
            exact.sort(Comparator
                    .comparing((Object[] m) -> !((Domain) m[0]).owner.equals(ownerId))   // 自己的排最前
                    .thenComparingLong(m -> ((Domain) m[0]).createdAt));
            return exact.get(0);
        }

        // ④ 兼容旧写法 "名2"（没写括号时按末尾数字当序号）
        if (index == null) {
            int j = pure.length();
            while (j > 0 && Character.isDigit(pure.charAt(j - 1))) j--;
            if (j > 0 && j < pure.length()) {
                String digits = pure.substring(j);
                try {
                    int k = Integer.parseInt(digits);
                    if (k >= 2) {
                        index = k;
                        pure = pure.substring(0, j);
                    }
                } catch (Exception ignored) {
                }
            }
        }

        if (pure.isEmpty()) {
            source.sendError(Text.translatable("domain.command.error.not_found", domainArg, ownerName));
            return null;
        }

        // ⑤ 收集候选（限定当前维度；可按 @主人 过滤）
        UUID ownerFilter = (ownerFilterName == null) ? null : resolvePlayerUuid(server, ownerFilterName);
        List<Object[]> matches = new ArrayList<>(); // {Domain, ServerWorld}
        for (Domain d : DomainService.getStorage(world).getAll()) {
            if (d == null || d.owner == null) continue;
            boolean owned = d.owner.equals(ownerId);
            boolean granted = includeGranted && d.grantedPlayers != null && d.grantedPlayers.contains(ownerId);
            if (!owned && !granted) continue;
            if (!pure.equals(d.name)) continue;
            if (ownerFilter != null && !ownerFilter.equals(d.owner)) continue;
            matches.add(new Object[]{d, world});
        }
        if (matches.isEmpty()) {
            source.sendError(Text.translatable("domain.command.error.not_found", domainArg, ownerName));
            return null;
        }

        // 排序：自己创建的排最前（手输纯名时默认命中自己的），其余按创建时间
        final UUID me = ownerId;
        matches.sort(Comparator
                .comparing((Object[] m) -> !((Domain) m[0]).owner.equals(me))
                .thenComparingLong(m -> ((Domain) m[0]).createdAt));

        // 纯名（无序号）→ 取排序后的第 1 个（自己的优先）
        if (index == null) {
            return matches.get(0);
        }
        if (index < 1 || index > matches.size()) {
            source.sendError(Text.translatable("domain.command.error.not_found", domainArg, ownerName));
            return null;
        }
        return matches.get(index - 1);
    }

    /**
     * 名字 → UUID。依次尝试：在线 → 输入本身是 UUID → 服务端 usercache → 授权名字缓存 → Mojang 网络。
     * 加 usercache 与名字缓存的目的是：**玩家离线（甚至 usercache 已过期）也能撤销权限**。
     */
    private static UUID resolvePlayerUuid(MinecraftServer server, String name) {
        if (name == null || name.isEmpty()) return null;
        name = name.trim();

        // ① 在线
        ServerPlayerEntity online = server.getPlayerManager().getPlayer(name);
        if (online != null) return online.getUuid();

        // ② 输入本身就是 UUID（usercache 也过期时的兜底，shares 里会显示 UUID）
        try {
            return UUID.fromString(name);
        } catch (Exception ignored) {
        }

        // ③ 授权时记录的名字缓存（永久保留，不受 usercache 过期影响）
        try {
            UUID remembered = DomainGrantNames.uuidOf(name);
            if (remembered != null) return remembered;
        } catch (Exception ignored) {
        }

        // ④ Mojang 网络（最后兜底）
        try {
            Optional<GameProfile> profile = server.getApiServices().profileResolver().getProfileByName(name);
            if (profile.isPresent()) return profile.get().id();
        } catch (Exception ignored) {
        }
        return null;
    }

    /** UUID → 玩家名（在线优先，其次 usercache / 授权名字缓存，最后 profileResolver）。 */
    private static String resolvePlayerName(MinecraftServer server, UUID uuid) {
        if (uuid == null) return null;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p.getUuid().equals(uuid)) return p.getGameProfile().name();
        }
        try {
            String remembered = DomainGrantNames.nameOf(uuid);
            if (remembered != null && !remembered.isEmpty()) return remembered;
        } catch (Exception ignored) {
        }
        try {
            Optional<GameProfile> profile = server.getApiServices().profileResolver().getProfileById(uuid);
            if (profile.isPresent()) return profile.get().name();
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 解析失败的兜底（用于补全时不抛异常）。 */
    private static String resolvePlayerNameQuiet(MinecraftServer server, UUID uuid) {
        try {
            String n = resolvePlayerName(server, uuid);
            return n != null ? n : uuid.toString();
        } catch (Exception e) {
            return uuid.toString();
        }
    }
}
