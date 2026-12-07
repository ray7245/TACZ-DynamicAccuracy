package dev.caecorthus.taczda;

import com.tacz.guns.api.event.common.GunFirePostEvent;
import dev.caecorthus.taczda.spread.DynamicSpread;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Entry point. The whole mechanic is server-authoritative: TACZ computes bullet spread on the server inside
 * {@code ModernKineticGunScriptAPI#shootOnce}, so the mod has to run where the shot is resolved (integrated server
 * in single-player, or the dedicated server) to change anything.
 * 入口。整个机制是服务端权威的：TACZ 在服务端的 {@code ModernKineticGunScriptAPI#shootOnce} 里计算子弹散布，
 * 因此模组必须运行在结算射击的一侧（单机的内置服务端，或专用服务端）才能生效。
 */
public final class TaczDynamicAccuracy implements ModInitializer {
    public static final String MOD_ID = "tacz_dynamic_accuracy";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    // Temporary diagnostics: the first shots of a session are written to the game log.
    // 临时诊断：一场游戏的前若干枪写进日志。
    private static final AtomicInteger DEBUG_BUDGET = new AtomicInteger(80);

    public static void debug(String format, Object... args) {
        if (DEBUG_BUDGET.getAndDecrement() > 0) {
            LOGGER.info("[taczda] " + format, args);
        }
    }

    @Override
    public void onInitialize() {
        // A shot was fully resolved (bullets spawned); add this shot's gain afterwards so the shot itself is
        // still fired with the penalty it started with. / 一枪结算完毕（子弹已生成）后再累计本枪的增益，
        // 保证这一枪仍按开枪前的惩罚计算散布。
        GunFirePostEvent.EVENT.register(event -> {
            if (event.getLogicalSide().isServer()) {
                DynamicSpread.onShot(event.getShooter(), event.getGunItemStack());
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(DynamicSpread::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> DynamicSpread.forget(handler.player));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> DynamicSpread.clear());
    }
}
