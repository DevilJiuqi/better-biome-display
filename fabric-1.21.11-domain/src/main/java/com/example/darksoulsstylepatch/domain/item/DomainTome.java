package com.example.darksoulsstylepatch.domain.item;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.world.World;

/**
 * 领域管理之书（Domain Tome）：
 * - 有领域时：右键直接进入领域设置界面，通过参数切换表（下拉框）切换要调整的领域
 * - 无领域时：显示"还没有领域"提示界面（含关闭按钮）
 *
 * <p>服务端适配说明：本类属于 main 源集（专用服务器也会加载），
 * 因此**不能直接引用**任何 {@code net.minecraft.client.*} 或屏幕类。
 * "打开哪个界面"的判定与开界面动作，全部由客户端在启动时通过
 * {@link #clientHandler} 注入，服务端下该字段为 null，{@code use()} 只是返回 SUCCESS。</p>
 */
public class DomainTome extends Item {

    /** 客户端侧的处理者（由 DspClientMod 在客户端启动时注入；服务端恒为 null）。 */
    public interface ClientHandler {
        /**
         * 处理"使用领域之书"的客户端逻辑（决定打开哪个界面）。
         *
         * @return true = 已处理（客户端打开界面 / 已给出提示）
         */
        boolean openFor(PlayerEntity user);
    }

    /** 客户端处理者；服务端为 null，因此专用服务器不会触发任何客户端类加载。 */
    public static volatile ClientHandler clientHandler = null;

    public DomainTome(Settings settings) {
        super(settings);
    }

    @Override
    public ActionResult use(World world, PlayerEntity user, Hand hand) {
        if (world.isClient() && clientHandler != null) {
            clientHandler.openFor(user);
        }
        return ActionResult.SUCCESS;
    }
}
