package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.client.BiomeSettingsScreen;
import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.item.DomainTome;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;

import java.util.List;

/**
 * 「领域之书」的客户端逻辑：决定右键时打开哪个界面。
 *
 * <p>原实现写在 {@code DomainTome.use()} 里，但那里是 main 源集（服务端也会加载），
 * 直接引用 {@code MinecraftClient} / 设置界面会导致专用服务器 {@code NoClassDefFoundError}。
 * 现在改为在客户端启动时注入到 {@link DomainTome#clientHandler}，服务端不受影响。</p>
 */
public final class DomainTomeClient implements DomainTome.ClientHandler {

    private DomainTomeClient() {
    }

    /** 注册到物品上（DspClientMod 启动时调用一次）。 */
    public static void register() {
        DomainTome.clientHandler = new DomainTomeClient();
    }

    @Override
    public boolean openFor(PlayerEntity user) {
        // 单机/房主：存档里有任何领域即可进入（非自己创建的在切换表标 ☆）；
        // 多人玩家端：只有"自己创建 + 被授权"领域才进入，没有则显示"还没有领域"提示界面，
        // 绝不进入别人的无权限领域。
        List<Domain> editable = DomainManager.getEditable(user.getUuid());
        if (editable.isEmpty()) {
            MinecraftClient.getInstance().setScreen(new DomainManageScreen());
            return true;
        }

        // 默认打开：本次进入世界后"最后打开过的领域"（关闭设置界面时停在哪个就记哪个）；
        // 没记录（刚进世界）或该领域已不存在 → 参数切换表顺序的第一个（自己创建 → ★被授权 → ☆无权限）。
        // 注意：这里必须用 getDisplayList（已排序），不能用 getEditable().get(0)——
        // 后者单机下就是存储顺序，会先跳到"别人创建的无权限领域"。
        List<Domain> ordered = DomainManager.getDisplayList(user.getUuid());
        if (ordered.isEmpty()) ordered = editable;
        Domain remembered = DomainManager.getLastOpenedDomain();
        Domain target = (remembered != null && ordered.contains(remembered))
                ? remembered : ordered.get(0);

        // 参数还没下载（清单只给了摘要）→ 先请求，提示用户再点一次。
        // 直接打开会看到"全是默认值"的界面，且容易误保存覆盖真实参数。
        if (target != null && target.textConfig == null) {
            DomainClientNetwork.requestDomainDetail(target.id);
            user.sendMessage(Text.literal("领域参数正在加载，请稍一秒后再点一次。"), true);
            return true;
        }

        // keepSelectedDomain=true：就用这个领域，不要再被"参数切换表第一个"顶掉
        MinecraftClient.getInstance().setScreen(new BiomeSettingsScreen(target, true));
        return true;
    }
}
