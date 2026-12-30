package smp.legacy.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import smp.legacy.LegacySmp;

/** Remembers who placed each block. */
@Mixin(BlockItem.class)
public class BlockItemMixin {
   @Inject(method = "place(Lnet/minecraft/world/item/context/BlockPlaceContext;)Lnet/minecraft/world/InteractionResult;", at = @At("RETURN"))
   private void legacySmp$remember(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> cir) {
      if (cir.getReturnValue().consumesAction() && context.getLevel() instanceof ServerLevel level && context.getPlayer() instanceof ServerPlayer player) {
         LegacySmp.placed(level, context.getClickedPos(), player);
      }
   }
}
