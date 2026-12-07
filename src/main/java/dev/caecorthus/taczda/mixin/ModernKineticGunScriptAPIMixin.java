package dev.caecorthus.taczda.mixin;

import com.tacz.guns.item.ModernKineticGunScriptAPI;
import com.tacz.guns.resource.pojo.data.gun.InaccuracyType;
import dev.caecorthus.taczda.spread.DynamicSpread;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Multiplies the aimed inaccuracy by {@code (1 + accumulated spread)} at the point TACZ finalises it:
 * {@code Math.max(0, modifyProperty(INACCURACY, ...))} in {@code shootOnce(boolean)}. Everything before it
 * (state-based inaccuracy, attachments, heat, gun scripts) stays untouched, and the shot itself is resolved with
 * the spread accumulated from earlier shots because {@code GunFirePostEvent} adds the gain afterwards.
 * 在 TACZ 最终确定 inaccuracy 的位置（{@code shootOnce} 里的 {@code Math.max(0, modifyProperty(...))}）
 * 乘以 {@code (1 + 连射惩罚)}。前面的状态散布、配件、过热和枪械脚本都不受影响；本枪的惩罚在
 * {@code GunFirePostEvent} 里事后累计，所以开枪本身用的是之前的累计值。
 */
@Mixin(value = ModernKineticGunScriptAPI.class, remap = false)
public abstract class ModernKineticGunScriptAPIMixin {
    /** How much the accumulated spread is amplified when applied. / 连射惩罚作用到散布时的放大倍数。 */
    private static final double PENALTY_SCALE = 5.0;

    @Shadow
    private LivingEntity shooter;

    @Shadow
    private ItemStack itemStack;

    @Redirect(
            method = "shootOnce(Z)V",
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(FF)F"),
            remap = false
    )
    private float taczda$applyAccumulatedSpread(float floor, float value) {
        float inaccuracy = Math.max(floor, value);
        if (!(shooter instanceof ServerPlayerEntity player)) {
            return inaccuracy;
        }
        if (InaccuracyType.getInaccuracyType(shooter) != InaccuracyType.AIM) {
            return inaccuracy;
        }
        double spread = DynamicSpread.penalty(player, itemStack);
        return spread <= 0.0 ? inaccuracy : (float) (inaccuracy * (1.0 + PENALTY_SCALE * spread));
    }
}
