package com.grisha;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Команды /ai stick, /ai spawn, /ai stop. */
public final class AiCommands {
    private AiCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("ai")
            .then(Commands.literal("stick").executes(context -> giveStick(context.getSource())))
            .then(Commands.literal("spawn").executes(context -> spawnGrisha(context.getSource())))
            .then(Commands.literal("stop").executes(context -> stopGrisha(context.getSource())))
        );
    }

    private static int giveStick(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ItemStack stack = new ItemStack(Items.STICK);
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
        source.sendSuccess(() -> Component.literal(
            "Палочка ИИ выдана. Нажми ей ПКМ по блоку — Гриша построит маршрут и пойдёт к этому месту."), false);
        return 1;
    }

    private static int spawnGrisha(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();

        GrishaEntity grisha = new GrishaEntity(GrishaMod.GRISHA, level);
        float yaw = player.getYRot();
        grisha.snapTo(player.getX(), player.getY(), player.getZ(), yaw, 0.0F);
        grisha.setYHeadRot(yaw);
        grisha.setYBodyRot(yaw);

        if (!level.addFreshEntity(grisha)) {
            source.sendFailure(Component.literal("Не удалось создать Гришу."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(
            "Гриша создан. Возьми палочку командой /ai stick и кликни ей по блоку."), false);
        return 1;
    }

    private static int stopGrisha(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();
        Vec3 pos = player.position();
        AABB area = new AABB(pos.x - 128.0, pos.y - 64.0, pos.z - 128.0,
            pos.x + 128.0, pos.y + 64.0, pos.z + 128.0);
        List<GrishaEntity> grishas = level.getEntitiesOfClass(GrishaEntity.class, area);

        int count = 0;
        for (GrishaEntity grisha : grishas) {
            grisha.stopFollowing();
            count++;
        }
        final int stopped = count;
        if (stopped == 0) {
            source.sendFailure(Component.literal("Рядом нет Гриши."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Гриша остановлен (сброшено маршрутов: " + stopped + ")."), false);
        return 1;
    }
}
