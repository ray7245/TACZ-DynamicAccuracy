package dev.caecorthus.taczda.spread;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.CommonAssetsManager;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import com.tacz.guns.resource.pojo.data.gun.GunRecoil;
import com.tacz.guns.resource.pojo.data.gun.GunRecoilKeyFrame;
import dev.caecorthus.taczda.TaczDynamicAccuracy;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-weapon accumulated spread ("连射惩罚").
 *
 * <p>Rules, as specified:
 * <ul>
 *   <li>A weapon starts empty every time it is taken out (the main-hand gun item appears/changes).</li>
 *   <li>Each shot adds a contribution of {@code 0.5 * horizontalRecoil}.</li>
 *   <li>Every contribution decays on its own, smoothly, taking
 *       {@code 2 * verticalRecoil} seconds to reach 0, i.e. at
 *       {@code contribution / (2 * verticalRecoil)} per second.</li>
 *   <li>While aiming, the gun's {@code aim} inaccuracy is multiplied by {@code (1 + current total)}.</li>
 * </ul>
 *
 * <p>Because contributions decay independently, sustained fire reaches its maximum after
 * {@code 2 * verticalRecoil} seconds instead of growing without bound: about
 * {@code horizontalRecoil * verticalRecoil / (2 * shotInterval)} at full auto.
 * 每发子弹的惩罚各自平滑衰减，历时 {@code 2 × 垂直后坐力} 秒回满到 0；
 * 因此持续射击会在 {@code 2 × 垂直后坐力} 秒后达到最大值，而不是无限增长。
 */
public final class DynamicSpread {
    /** How much of the horizontal recoil each shot contributes. / 每枪贡献的水平后坐力比例。 */
    private static final double SHOT_GAIN = 0.5;
    /** A contribution takes this many times the vertical recoil, in seconds, to fully recover. / 单发贡献回满耗时 = 该系数 × 垂直后坐力（秒）。 */
    private static final double CONTRIBUTION_LIFETIME_FACTOR = 2.0;

    private static final Map<UUID, State> STATES = new HashMap<>();

    private DynamicSpread() {
    }

    /**
     * Resets the accumulator whenever a gun is taken out: the main hand has no gun, its gun id changes, or the
     * state was not holding anything before. / 每次把枪拿出来（手里没有枪、换成另一把枪、上一 tick 还没持枪）时清空。
     */
    public static void tick(MinecraftServer server) {
        long now = System.nanoTime();
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            State state = state(player);
            ItemStack stack = player.getMainHandStack();
            IGun gun = IGun.getIGunOrNull(stack);
            if (gun == null) {
                state.holding = false;
                state.gunId = null;
                state.shots.clear();
                continue;
            }
            Identifier gunId = gun.getGunId(stack);
            if (gunId == null) {
                state.holding = false;
                state.gunId = null;
                state.shots.clear();
                continue;
            }
            if (!state.holding || !gunId.equals(state.gunId)) {
                state.holding = true;
                state.gunId = gunId;
                state.shots.clear();
                continue;
            }
            GunData data = gunData(gunId);
            if (data != null) {
                purge(state, decayRate(data), now);
            }
        }
    }

    /**
     * Adds this shot's own contribution; called after the shot resolved. / 一枪结算后追加这一枪自己的惩罚值。
     */
    public static void onShot(LivingEntity shooter, ItemStack stack) {
        if (!(shooter instanceof ServerPlayerEntity player)) {
            return;
        }
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) {
            TaczDynamicAccuracy.debug("post no-gun shooter={}", shooter.getName().getString());
            return;
        }
        Identifier gunId = gun.getGunId(stack);
        if (gunId == null) {
            TaczDynamicAccuracy.debug("post no-gun-id shooter={}", shooter.getName().getString());
            return;
        }
        GunData data = gunData(gunId);
        if (data == null) {
            TaczDynamicAccuracy.debug("post no-data gun={}", gunId);
            return;
        }
        if (isShotgun(gunId)) {
            return;
        }

        long now = System.nanoTime();
        State state = state(player);
        if (!state.holding || !gunId.equals(state.gunId)) {
            state.holding = true;
            state.gunId = gunId;
            state.shots.clear();
        }

        purge(state, decayRate(data), now);
        double contribution = SHOT_GAIN * horizontalRecoil(data);
        if (contribution > 0.0) {
            state.shots.addLast(new Shot(now, contribution));
        }
        TaczDynamicAccuracy.debug("post gun={} contribution={} total={}",
                gunId, contribution, total(state, decayRate(data), now));
    }

    /**
     * Current accumulated spread for the held gun, with each contribution decayed independently.
     * 当前连射惩罚：每一发的贡献各自衰减后求和；不在持枪状态或枪不一致时返回 0。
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
        if (isShotgun(gunId)) {
            return 0.0;
        }
        long now = System.nanoTime();
        double rate = decayRate(data);
        purge(state, rate, now);
        return total(state, rate, now);
    }

    private static double total(State state, double rate, long now) {
        double total = 0.0;
        for (Shot shot : state.shots) {
            total += Math.max(0.0, shot.amount() - rate * secondsSince(shot, now));
        }
        return total;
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

    private static double secondsSince(Shot shot, long now) {
        return Math.max(0.0, (now - shot.nanos()) / 1.0E9);
    }

    /** Drops contributions that have fully recovered. / 丢弃已经回满到 0 的贡献。 */
    private static void purge(State state, double rate, long now) {
        if (rate <= 0.0) {
            return;
        }
        while (!state.shots.isEmpty()) {
            Shot oldest = state.shots.peekFirst();
            if (oldest.amount() - rate * secondsSince(oldest, now) <= 0.0) {
                state.shots.pollFirst();
            } else {
                break;
            }
        }
    }

    private static double decayRate(GunData data) {
        double horizontal = horizontalRecoil(data);
        double vertical = verticalRecoil(data);
        if (horizontal <= 0.0 || vertical <= 0.0) {
            return 0.0;
        }
        double contribution = SHOT_GAIN * horizontal;
        return contribution / (CONTRIBUTION_LIFETIME_FACTOR * vertical);
    }

    private static GunData gunData(Identifier gunId) {
        // The server's CommonAssetsManager can have gun indexes but no separate gun-data map; the index carries
        // the same GunData and is what TACZ's own shooting path uses. / 服务端的 CommonAssetsManager 可能只有
        // gunIndex 没有单独的 gunData 表；index 里就带着同一份 GunData，TACZ 自己的射击路径也是用它。
        CommonGunIndex index = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        if (index != null) {
            return index.getGunData();
        }
        CommonAssetsManager manager = CommonAssetsManager.getInstance();
        return manager == null ? null : manager.getGunData(gunId);
    }

    /** Shotguns are excluded from the accumulated spread. / 霰弹枪不吃连射惩罚。 */
    private static boolean isShotgun(Identifier gunId) {
        CommonGunIndex index = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        return index != null && "shotgun".equals(index.getType());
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

    private record Shot(long nanos, double amount) {
    }

    private static final class State {
        private boolean holding;
        private Identifier gunId;
        private final Deque<Shot> shots = new ArrayDeque<>();
    }
}
