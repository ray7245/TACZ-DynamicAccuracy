package dev.caecorthus.taczda.spread;

import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.CommonAssetsManager;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import com.tacz.guns.resource.pojo.data.gun.GunRecoil;
import com.tacz.guns.resource.pojo.data.gun.GunRecoilKeyFrame;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-weapon accumulated spread ("连射惩罚").
 *
 * <p>Rules, as specified:
 * <ul>
 *   <li>A weapon starts at 0 every time it is taken out (the main-hand gun item appears/changes).</li>
 *   <li>Each shot adds {@code 0.5 * horizontalRecoil}.</li>
 *   <li>The value decays smoothly by {@code horizontalRecoil} every {@code 2 * verticalRecoil} seconds,
 *       i.e. at {@code horizontalRecoil / (2 * verticalRecoil)} per second, clamped at 0.</li>
 *   <li>While aiming, the gun's {@code aim} inaccuracy is multiplied by {@code (1 + spread)}.</li>
 * </ul>
 *
 * <p>Horizontal recoil is the largest absolute yaw key-frame value, vertical recoil the largest positive pitch
 * key-frame value, both taken from the gun's base {@link GunData}. The decay is evaluated lazily from the
 * timestamp, so it is continuous rather than stepped per tick.
 * 连射惩罚状态：拿枪时归零，每枪加 {@code 0.5 * 水平后坐力}，并按
 * {@code 水平后坐力 / (2 * 垂直后坐力)} 每秒平滑衰减到 0；瞄准时 inaccuracy 乘以 {@code (1 + 惩罚)}。
 * 水平/垂直后坐力取 {@link GunData} 里 yaw 绝对值的峰值和 pitch 正值的峰值，衰减用时间戳惰性计算。
 */
public final class DynamicSpread {
    /** How much of the horizontal recoil each shot adds. / 每枪累计的水平后坐力比例。 */
    private static final double SHOT_GAIN = 0.5;
    /** Decay period is this many times the vertical recoil, in seconds. / 衰减周期 = 该系数 × 垂直后坐力（秒）。 */
    private static final double DECAY_PERIOD_FACTOR = 2.0;

    private static final Map<UUID, State> STATES = new HashMap<>();

    private DynamicSpread() {
    }

    /**
     * Resets the accumulator whenever a gun is taken out: the main hand has no gun, its gun id changes, or the
     * state was not holding anything before. / 每次把枪拿出来（手里没有枪、换成另一把枪、上一 tick 还没持枪）时归零。
     */
    public static void tick(MinecraftServer server) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            State state = state(player);
            ItemStack stack = player.getMainHandStack();
            IGun gun = IGun.getIGunOrNull(stack);
            if (gun == null) {
                state.holding = false;
                state.gunId = null;
                continue;
            }
            Identifier gunId = gun.getGunId(stack);
            if (gunId == null) {
                state.holding = false;
                state.gunId = null;
                continue;
            }
            if (!state.holding || !gunId.equals(state.gunId)) {
                state.holding = true;
                state.gunId = gunId;
                state.spread = 0.0;
                state.lastNanos = System.nanoTime();
            }
        }
    }

    /**
     * Adds this shot's gain; called after the shot resolved. / 一枪结算后累计本枪增益。
     */
    public static void onShot(LivingEntity shooter, ItemStack stack) {
        if (!(shooter instanceof ServerPlayerEntity player)) {
            return;
        }
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) {
            return;
        }
        Identifier gunId = gun.getGunId(stack);
        if (gunId == null) {
            return;
        }
        GunData data = gunData(gunId);
        if (data == null) {
            return;
        }

        State state = state(player);
        long now = System.nanoTime();
        if (!state.holding || !gunId.equals(state.gunId)) {
            state.holding = true;
            state.gunId = gunId;
            state.spread = 0.0;
            state.lastNanos = now;
        }

        state.spread = decayed(state, data, now) + SHOT_GAIN * horizontalRecoil(data);
        state.lastNanos = now;
    }

    /**
     * Current accumulated spread for the held gun, after applying time decay.
     * 当前连射惩罚（已按时间衰减）；不在持枪状态或枪不一致时返回 0。
     */
    public static double penalty(ServerPlayerEntity player, ItemStack stack) {
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) {
            return 0.0;
        }
        Identifier gunId = gun.getGunId(stack);
        if (gunId == null) {
            return 0.0;
        }
        State state = STATES.get(player.getUuid());
        if (state == null || !state.holding || !gunId.equals(state.gunId)) {
            return 0.0;
        }
        GunData data = gunData(gunId);
        if (data == null) {
            return 0.0;
        }
        long now = System.nanoTime();
        state.spread = decayed(state, data, now);
        state.lastNanos = now;
        return state.spread;
    }

    public static void forget(ServerPlayerEntity player) {
        STATES.remove(player.getUuid());
    }

    public static void clear() {
        STATES.clear();
    }

    private static State state(ServerPlayerEntity player) {
        return STATES.computeIfAbsent(player.getUuid(), uuid -> new State());
    }

    private static double decayed(State state, GunData data, long now) {
        double horizontal = horizontalRecoil(data);
        double vertical = verticalRecoil(data);
        if (horizontal <= 0.0) {
            return 0.0;
        }
        double rate = vertical > 1.0E-6 ? horizontal / (DECAY_PERIOD_FACTOR * vertical) : 0.0;
        double elapsedSeconds = Math.max(0.0, (now - state.lastNanos) / 1.0E9);
        return Math.max(0.0, state.spread - rate * elapsedSeconds);
    }

    private static GunData gunData(Identifier gunId) {
        CommonAssetsManager manager = CommonAssetsManager.getInstance();
        return manager == null ? null : manager.getGunData(gunId);
    }

    /** Peak horizontal kick: largest absolute yaw key-frame value. / 水平后坐力：yaw 关键帧绝对值的峰值。 */
    private static double horizontalRecoil(GunData data) {
        GunRecoil recoil = data.getRecoil();
        return recoil == null ? 0.0 : peak(recoil.getYaw(), true);
    }

    /** Peak vertical kick: largest positive pitch key-frame value. / 垂直后坐力：pitch 关键帧正值的峰值。 */
    private static double verticalRecoil(GunData data) {
        GunRecoil recoil = data.getRecoil();
        return recoil == null ? 0.0 : peak(recoil.getPitch(), false);
    }

    private static double peak(GunRecoilKeyFrame[] frames, boolean absolute) {
        if (frames == null) {
            return 0.0;
        }
        double peak = 0.0;
        for (GunRecoilKeyFrame frame : frames) {
            if (frame == null || frame.getValue() == null) {
                continue;
            }
            for (float value : frame.getValue()) {
                double candidate = absolute ? Math.abs(value) : value;
                if (candidate > peak) {
                    peak = candidate;
                }
            }
        }
        return peak;
    }

    private static final class State {
        private boolean holding;
        private Identifier gunId;
        private double spread;
        private long lastNanos;
    }
}
