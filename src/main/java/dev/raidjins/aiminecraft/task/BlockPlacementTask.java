package dev.raidjins.aiminecraft.task;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class BlockPlacementTask {
    private enum State {
        IDLE,
        PLACING
    }

    private static State state = State.IDLE;
    private static String blockName = "";
    private static BlockPos targetBlock;
    private static int placementTicks;
    private static int selectedHotbarSlotBeforeTask = -1;

    private BlockPlacementTask() {
    }

    public static void start(Minecraft client, String itemName) {
        if (client.player == null || client.level == null) {
            return;
        }
        if (itemName == null || itemName.isBlank()) {
            tell(client, "Не указано, какой блок поставить.");
            return;
        }

        Block block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(itemName));
        if (block == null || block == net.minecraft.world.level.block.Blocks.AIR) {
            tell(client, "Неизвестный блок: " + itemName);
            return;
        }

        if (!selectBlockItem(client, block.asItem())) {
            tell(client, "Положи " + itemName + " в панель быстрого доступа.");
            return;
        }

        BlockPos target = findPlacementTarget(client);
        if (target == null) {
            restoreSelectedSlot(client);
            tell(client, "Рядом не нашёл подходящей поверхности для установки блока.");
            return;
        }

        blockName = itemName;
        targetBlock = target;
        placementTicks = 0;
        state = State.PLACING;
        tell(client, "Устанавливаю блок " + itemName + ".");
    }

    public static void tick(Minecraft client) {
        if (state != State.PLACING) {
            return;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            stop(client, "Размещение блока остановлено: мир закрыт.");
            return;
        }

        BlockState stateAtTarget = client.level.getBlockState(targetBlock);
        if (!stateAtTarget.getCollisionShape(client.level, targetBlock).isEmpty()) {
            stop(client, "Блок " + blockName + " установлен.");
            return;
        }

        BlockPos support = findSupport(client, targetBlock);
        if (support == null) {
            stop(client, "Поверхность для блока больше недоступна.");
            return;
        }

        Direction face = Direction.UP;
        if (support.getY() > targetBlock.getY()) {
            face = Direction.DOWN;
        } else if (support.getX() > targetBlock.getX()) {
            face = Direction.WEST;
        } else if (support.getX() < targetBlock.getX()) {
            face = Direction.EAST;
        } else if (support.getZ() > targetBlock.getZ()) {
            face = Direction.NORTH;
        } else if (support.getZ() < targetBlock.getZ()) {
            face = Direction.SOUTH;
        }

        Vec3 hit = Vec3.atCenterOf(support).relative(face, 0.5);
        BlockHitResult hitResult = new BlockHitResult(hit, face, support, false);
        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hitResult);

        placementTicks++;
        if (placementTicks > 60) {
            stop(client, "Не удалось установить блок " + blockName + ".");
        }
    }

    private static BlockPos findPlacementTarget(Minecraft client) {
        Direction facing = Direction.fromYRot(client.player.getYRot());
        BlockPos base = client.player.blockPosition();

        BlockPos[] candidates = new BlockPos[]{
                base.relative(facing),
                base.relative(facing).above(),
                base.above().relative(facing),
                base.relative(facing.getClockWise()),
                base.relative(facing.getCounterClockWise())
        };
        for (BlockPos candidate : candidates) {
            if (candidate.getY() < client.level.getMinY()
                    || candidate.getY() > client.level.getMaxY()) {
                continue;
            }
            if (client.level.getBlockState(candidate).getCollisionShape(client.level, candidate).isEmpty()
                    && findSupport(client, candidate) != null) {
                return candidate;
            }
        }
        return null;
    }

    private static BlockPos findSupport(Minecraft client, BlockPos target) {
        if (!client.level.getBlockState(target.below()).getCollisionShape(client.level, target.below()).isEmpty()) {
            return target.below();
        }
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos support = target.relative(direction);
            if (!client.level.getBlockState(support).getCollisionShape(client.level, support).isEmpty()) {
                return support;
            }
        }
        return null;
    }

    private static boolean selectBlockItem(Minecraft client, Item item) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = client.player.getInventory().getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) {
                selectedHotbarSlotBeforeTask = client.player.getInventory().getSelectedSlot();
                client.player.getInventory().setSelectedSlot(slot);
                return true;
            }
        }
        return false;
    }

    private static void restoreSelectedSlot(Minecraft client) {
        if (selectedHotbarSlotBeforeTask >= 0 && client.player != null) {
            client.player.getInventory().setSelectedSlot(selectedHotbarSlotBeforeTask);
        }
        selectedHotbarSlotBeforeTask = -1;
    }

    public static boolean isActive() {
        return state != State.IDLE;
    }

    public static String getStatus() {
        return state == State.IDLE
                ? "Сейчас нет активной задачи."
                : "Устанавливаю блок " + blockName + ".";
    }

    public static void stop(Minecraft client, String message) {
        boolean wasActive = state != State.IDLE;
        state = State.IDLE;
        targetBlock = null;
        placementTicks = 0;
        blockName = "";
        restoreSelectedSlot(client);
        if (wasActive && client.player != null && message != null) {
            tell(client, message);
        }
    }

    private static void tell(Minecraft client, String message) {
        if (client.player != null) {
            client.player.sendSystemMessage(Component.literal(message));
        }
    }
}
