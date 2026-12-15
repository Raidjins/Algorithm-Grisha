package dev.raidjins.aiminecraft.task;

import dev.raidjins.aiminecraft.ai.AiStep;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

public final class NpcAgentManager {
    private static final int SEARCH_RADIUS = 80;
    private static final int MAX_TREE_BLOCKS = 512;
    private static final int JUMP_RETRY_TICKS = 4;
    private static final int ROUTE_PROGRESS_INTERVAL = 20;
    private static final double FOLLOW_SPEED = 1.35;
    private static final double FOLLOW_STOP_DISTANCE_SQUARED = 6.25;
    private static final double ITEM_PICKUP_RADIUS_SQUARED = 6.25;
    private static final double PARKOUR_JUMP_SPEED = 1.7;
    private static final String PATH_STICK_NAME = "Палочка Гриши";
    private static final Map<UUID, NpcAgent> AGENTS = new HashMap<>();
    private static volatile ClientView clientView = ClientView.empty();
    private static MinecraftServer attachedServer;

    private NpcAgentManager() {
    }

    public static void spawn(Minecraft client) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            return;
        }
        attachServer(server);
        UUID ownerId = client.player.getUUID();
        server.execute(() -> spawnOnServer(server, ownerId));
    }

    public static void tick(Minecraft client) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            clientView = ClientView.empty();
            attachedServer = null;
            return;
        }

        attachServer(server);
        server.execute(() -> tickServer(server));
        if (client.player.tickCount % 10 == 0) {
            UUID ownerId = client.player.getUUID();
            server.execute(() -> updateClientView(client, server, ownerId));
        }
    }

    public static ClientView getClientView() {
        return clientView;
    }

    private static void attachServer(MinecraftServer server) {
        if (attachedServer != server) {
            attachedServer = server;
            server.execute(AGENTS::clear);
            clientView = ClientView.empty();
        }
    }

    public static void submitPlan(Minecraft client, List<AiStep> steps) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            clientView = ClientView.withStatus("Поручения доступны только в одиночном мире.");
            return;
        }
        attachServer(server);
        UUID ownerId = client.player.getUUID();
        server.execute(() -> {
            NpcAgent agent = AGENTS.get(ownerId);
            if (agent == null) {
                tell(server, ownerId, "Сначала создай NPC командой //ai spawn.");
                return;
            }
            if (!agent.steps.isEmpty()) {
                tell(server, ownerId, "NPC уже выполняет поручение. Останови его перед новым.");
                return;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            Entity entity = owner == null ? null : owner.level().getEntity(agent.entityId);
            if (entity instanceof GrishaEntity grisha) {
                haltMovement(grisha);
            }
            agent.followOwner = false;
            agent.comeToOwner = false;
            agent.followRetryTicks = 0;
            agent.manualRouteActive = false;
            agent.manualTarget = null;
            agent.route = List.of();
            agent.steps = List.copyOf(steps);
            agent.failedJumps.clear();
            agent.jumpFailureCounts.clear();
            agent.routeTarget = null;
            agent.stepIndex = 0;
            agent.status = "Получил поручение, готовлю первый шаг.";
            beginNextStep(server, agent);
        });
    }

    public static void stop(Minecraft client) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            return;
        }
        attachServer(server);
        UUID ownerId = client.player.getUUID();
        server.execute(() -> {
            NpcAgent agent = AGENTS.get(ownerId);
            if (agent == null || (agent.steps.isEmpty() && !agent.manualRouteActive)) {
                tell(server, ownerId, "У NPC нет активного поручения.");
                return;
            }
            if (!agent.steps.isEmpty()) {
                finishTask(server, agent, false, "Поручение остановлено.");
                return;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            Entity entity = owner == null ? null : owner.level().getEntity(agent.entityId);
            if (entity instanceof GrishaEntity grisha) {
                haltMovement(grisha);
            }
            agent.manualRouteActive = false;
            agent.manualTarget = null;
            agent.route = List.of();
            agent.status = "Маршрут остановлен.";
            tell(server, ownerId, agent.status);
        });
    }

    public static void givePathStick(Minecraft client) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            return;
        }
        attachServer(server);
        UUID ownerId = client.player.getUUID();
        server.execute(() -> {
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            if (owner == null) {
                return;
            }
            ItemStack pathStick = new ItemStack(Items.STICK);
            pathStick.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                    Component.literal(PATH_STICK_NAME));
            if (!owner.getInventory().add(pathStick)) {
                owner.drop(pathStick, false);
            }
            tell(server, ownerId, "Выдана палочка маршрута. Нажми ПКМ по блоку, чтобы отправить Гришу.");
        });
    }

    public static boolean isPathStick(ItemStack stack) {
        return stack.is(Items.STICK) && stack.getHoverName().getString().equals(PATH_STICK_NAME);
    }

    public static void navigateToBlock(Minecraft client, BlockPos target) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            return;
        }
        attachServer(server);
        UUID ownerId = client.player.getUUID();
        server.execute(() -> {
            NpcAgent agent = AGENTS.get(ownerId);
            if (agent == null) {
                tell(server, ownerId, "Сначала создай Гришу командой //ai spawn.");
                return;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            Entity entity = owner == null ? null : owner.level().getEntity(agent.entityId);
            if (!(entity instanceof GrishaEntity grisha) || !grisha.isAlive()) {
                tell(server, ownerId, "Гриша не найден. Создай его заново: //ai spawn.");
                return;
            }
            if (!agent.steps.isEmpty()) {
                finishTask(server, agent, false, "Поручение остановлено: строю маршрут к указанному блоку.");
            }
            agent.followOwner = false;
            agent.comeToOwner = false;
            agent.manualRouteActive = false;
            agent.manualTarget = null;
            agent.route = List.of();
            haltMovement(grisha);
            List<TreePathfinder.PathStep> path =
                    TreePathfinder.findRouteToBlock(owner.level(), grisha.blockPosition(), target);
            if (path.isEmpty()) {
                agent.manualRouteActive = false;
                agent.manualTarget = null;
                agent.route = List.of();
                agent.status = "Не удалось построить безопасный маршрут к блоку.";
                tell(server, ownerId, agent.status);
                return;
            }
            agent.manualRouteActive = true;
            agent.manualTarget = target.immutable();
            agent.routeTarget = target.immutable();
            agent.failedJumps.clear();
            agent.jumpFailureCounts.clear();
            agent.route = List.copyOf(path);
            agent.routeIndex = 0;
            agent.jumpRequestedStep = null;
            agent.jumpWasAirborne = false;
            agent.stuckTicks = 0;
            agent.lastRouteDistance = Double.NaN;
            agent.routeProgressCheckTick = grisha.tickCount;
            haltMovement(grisha);
            agent.status = "Построен маршрут к " + target.toShortString() + ".";
            if (reachedRouteStep(grisha, path.get(path.size() - 1))) {
                agent.manualRouteActive = false;
                agent.status = "Уже нахожусь у указанного блока.";
            } else {
                driveWaypoint(agent, grisha, 1.5);
            }
            tell(server, ownerId, agent.status);
        });
    }

    public static void setFollowing(Minecraft client, boolean following) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            return;
        }
        attachServer(server);
        UUID ownerId = client.player.getUUID();
        server.execute(() -> {
            NpcAgent agent = AGENTS.get(ownerId);
            if (agent == null) {
                tell(server, ownerId, "Сначала создай Гришу командой //ai spawn.");
                return;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            Entity entity = owner == null ? null : owner.level().getEntity(agent.entityId);
            if (!(entity instanceof GrishaEntity grisha) || !grisha.isAlive()) {
                tell(server, ownerId, "Гриша не найден. Создай его заново: //ai spawn.");
                return;
            }

            agent.followOwner = following;
            agent.comeToOwner = false;
            agent.manualRouteActive = false;
            agent.manualTarget = null;
            agent.route = List.of();
            if (!following && !agent.steps.isEmpty()) {
                finishTask(server, agent, false, "Поручение остановлено: Гриша остаётся на месте.");
            }
            haltMovement(grisha);
            if (agent.steps.isEmpty()) {
                agent.route = List.of();
                agent.followRetryTicks = 0;
            }
            agent.status = following ? "Иду за владельцем." : "Стою на месте.";
            tell(server, ownerId, following ? "Гриша снова следует за тобой." : "Гриша остановился на месте.");
        });
    }

    public static void comeToOwner(Minecraft client) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) {
            return;
        }
        attachServer(server);
        UUID ownerId = client.player.getUUID();
        server.execute(() -> {
            NpcAgent agent = AGENTS.get(ownerId);
            if (agent == null) {
                tell(server, ownerId, "Сначала создай Гришу командой //ai spawn.");
                return;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            Entity entity = owner == null ? null : owner.level().getEntity(agent.entityId);
            if (!(entity instanceof GrishaEntity grisha) || !grisha.isAlive()) {
                tell(server, ownerId, "Гриша не найден. Создай его заново: //ai spawn.");
                return;
            }
            if (!agent.steps.isEmpty()) {
                finishTask(server, agent, false, "Поручение остановлено: Гриша идёт к тебе.");
            }
            agent.followOwner = false;
            agent.comeToOwner = true;
            agent.manualRouteActive = false;
            agent.manualTarget = null;
            agent.route = List.of();
            agent.followRetryTicks = 0;
            haltMovement(grisha);
            tell(server, ownerId, "Гриша бежит к тебе.");
        });
    }

    private static void spawnOnServer(MinecraftServer server, UUID ownerId) {
        ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
        if (owner == null) {
            return;
        }
        NpcAgent existingAgent = AGENTS.get(ownerId);
        if (existingAgent != null) {
            Entity existing = owner.level().getEntity(existingAgent.entityId);
            if (existing instanceof GrishaEntity grisha && grisha.isAlive()) {
                tell(server, ownerId, "Гриша уже в мире.");
                return;
            }
            AGENTS.remove(ownerId);
        }

        Component displayName = Component.literal("Гриша");
        AABB nearby = owner.getBoundingBox().inflate(SEARCH_RADIUS);
        GrishaEntity existingGrisha = owner.level().getEntitiesOfClass(GrishaEntity.class, nearby,
                grisha -> grisha.isTame() && grisha.isOwnedBy(owner))
                .stream().findFirst().orElse(null);

        GrishaEntity grisha = existingGrisha;
        if (grisha == null) {
            Entity created = GrishaEntityType.GRISHA.create(owner.level(), EntitySpawnReason.COMMAND);
            if (!(created instanceof GrishaEntity createdGrisha)) {
                tell(server, ownerId, "Не удалось создать Гришу.");
                return;
            }
            grisha = createdGrisha;
            grisha.setPos(owner.getX() + 1.0, owner.getY(), owner.getZ() + 1.0);
            grisha.setYRot(owner.getYRot());
            grisha.setXRot(0.0F);
            grisha.setTame(true, false);
            grisha.setOwner(owner);
            grisha.setPersistenceRequired();
            grisha.setCustomName(displayName);
            grisha.setCustomNameVisible(true);
            if (!owner.level().addFreshEntity(grisha)) {
                tell(server, ownerId, "Не удалось добавить Гришу в мир.");
                return;
            }
        }

        NpcAgent agent = new NpcAgent(ownerId, grisha.getId());
        AGENTS.put(ownerId, agent);
        tell(server, ownerId, "Гриша появился и будет следовать за тобой. Нажми I, чтобы открыть его окно.");
    }

    private static void tickServer(MinecraftServer server) {
        for (NpcAgent agent : AGENTS.values()) {
            ServerPlayer owner = server.getPlayerList().getPlayer(agent.ownerId);
            if (owner == null) {
                continue;
            }
            ServerLevel level = owner.level();
            Entity entity = level.getEntity(agent.entityId);
            if (!(entity instanceof GrishaEntity grisha) || !grisha.isAlive()) {
                agent.status = "Гриша не найден в загруженной области. Используй //ai spawn.";
                continue;
            }
            boolean taskWasActive = !agent.steps.isEmpty();
            if (taskWasActive) {
                tickTask(server, agent, level, grisha);
            } else if (agent.manualRouteActive) {
                tickManualRoute(agent, level, grisha);
            } else if (agent.comeToOwner) {
                tickComeToOwner(agent, owner, grisha);
            } else if (agent.followOwner) {
                tickFollow(agent, owner, grisha);
            }
            if (pickupNearbyItems(agent, level, grisha) && !taskWasActive && agent.steps.isEmpty()) {
                agent.status = "Подобрал предметы рядом.";
            }
        }
    }

    private static void tickManualRoute(NpcAgent agent, ServerLevel level, GrishaEntity grisha) {
        if (agent.route.isEmpty()) {
            agent.manualRouteActive = false;
            return;
        }
        TreePathfinder.PathStep step = agent.route.get(agent.routeIndex);
        if (reachedRouteStep(grisha, step)) {
            agent.routeIndex++;
            agent.jumpRequestedStep = null;
            agent.jumpWasAirborne = false;
            agent.lastRouteDistance = Double.NaN;
            agent.routeProgressCheckTick = grisha.tickCount;
            agent.stuckTicks = 0;
            if (agent.routeIndex < agent.route.size()) {
                driveWaypoint(agent, grisha, 1.5);
                return;
            }
            haltMovement(grisha);
            agent.manualRouteActive = false;
            agent.status = "Пришёл к указанному месту.";
            return;
        }
        boolean missedJump = missedJumpLanding(agent, grisha, step);
        if (missedJump) {
            rememberFailedJump(agent, step);
        }
        if (missedJump || routeHasStalled(agent, grisha, step.position(), 80)) {
            haltMovement(grisha);
            List<TreePathfinder.PathStep> revised =
                    TreePathfinder.findRouteToBlock(
                            level, grisha.blockPosition(), agent.manualTarget, agent.failedJumps);
            if (revised.isEmpty()) {
                revised = TreePathfinder.findRouteToBlock(
                        level, grisha.blockPosition(), agent.manualTarget);
            }
            if (revised.isEmpty()) {
                agent.manualRouteActive = false;
                agent.route = List.of();
                agent.status = "Маршрут заблокирован, не удалось найти обход.";
                return;
            }
            agent.route = List.copyOf(revised);
            agent.routeIndex = 0;
            agent.jumpRequestedStep = null;
            agent.jumpWasAirborne = false;
            agent.stuckTicks = 0;
            agent.lastRouteDistance = Double.NaN;
            agent.routeProgressCheckTick = grisha.tickCount;
            driveWaypoint(agent, grisha, 1.5);
            return;
        }
        driveWaypoint(agent, grisha, 1.5);
    }

    private static boolean pickupNearbyItems(NpcAgent agent, ServerLevel level, GrishaEntity grisha) {
        boolean pickedUpAny = false;
        AABB searchArea = grisha.getBoundingBox().inflate(2.5);
        List<ItemEntity> nearbyItems = level.getEntitiesOfClass(ItemEntity.class, searchArea,
                item -> item.isAlive() && !item.hasPickUpDelay()
                        && item.position().distanceToSqr(grisha.position()) <= ITEM_PICKUP_RADIUS_SQUARED);
        nearbyItems.sort(Comparator.comparingDouble(item -> grisha.distanceToSqr(item)));

        for (ItemEntity itemEntity : nearbyItems) {
            ItemStack droppedStack = itemEntity.getItem();
            if (droppedStack.isEmpty()) {
                continue;
            }
            int originalCount = droppedStack.getCount();
            ItemStack remaining = agent.inventory.addItem(droppedStack.copy());
            int pickedUpCount = originalCount - remaining.getCount();
            if (pickedUpCount == 0) {
                continue;
            }
            pickedUpAny = true;
            if (remaining.isEmpty()) {
                itemEntity.discard();
            } else {
                itemEntity.setItem(remaining);
            }
        }
        return pickedUpAny;
    }

    private static void tickFollow(NpcAgent agent, ServerPlayer owner, GrishaEntity grisha) {
        if (grisha.distanceToSqr(owner) <= FOLLOW_STOP_DISTANCE_SQUARED) {
            haltMovement(grisha);
            agent.followRetryTicks = 0;
            agent.status = "Рядом с владельцем.";
            return;
        }

        if (agent.followRetryTicks > 0) {
            agent.followRetryTicks--;
            return;
        }
        if (grisha.getNavigation().isDone()) {
            if (grisha.getNavigation().moveTo(owner, FOLLOW_SPEED)) {
                agent.followRetryTicks = 10;
                agent.status = "Бегу за владельцем по маршруту.";
            } else {
                agent.followRetryTicks = 20;
                agent.status = "Не нашёл путь к владельцу, пробую снова.";
            }
        }
    }

    private static void tickComeToOwner(NpcAgent agent, ServerPlayer owner, GrishaEntity grisha) {
        if (grisha.distanceToSqr(owner) <= FOLLOW_STOP_DISTANCE_SQUARED) {
            haltMovement(grisha);
            agent.comeToOwner = false;
            agent.followRetryTicks = 0;
            agent.status = "Пришёл к владельцу.";
            return;
        }
        if (agent.followRetryTicks > 0) {
            agent.followRetryTicks--;
            return;
        }
        if (grisha.getNavigation().isDone()) {
            if (grisha.getNavigation().moveTo(owner, FOLLOW_SPEED + 0.2)) {
                agent.followRetryTicks = 5;
                agent.status = "Бегу к владельцу.";
            } else {
                agent.followRetryTicks = 20;
                agent.status = "Не нашёл путь к владельцу, пробую снова.";
            }
        }
    }

    private static boolean reachedRouteGoal(GrishaEntity grisha, BlockPos goal) {
        double dx = grisha.getX() - (goal.getX() + 0.5);
        double dz = grisha.getZ() - (goal.getZ() + 0.5);
        return dx * dx + dz * dz < 0.36
                && Math.abs(grisha.getY() - goal.getY()) < 0.75;
    }

    private static boolean reachedRouteStep(GrishaEntity grisha, TreePathfinder.PathStep step) {
        boolean jumpStep = step.action() == TreePathfinder.MoveAction.JUMP
                || step.action() == TreePathfinder.MoveAction.PARKOUR_JUMP;
        return reachedRouteGoal(grisha, step.position()) && (!jumpStep || grisha.onGround());
    }

    private static boolean missedJumpLanding(
            NpcAgent agent, GrishaEntity grisha, TreePathfinder.PathStep step) {
        boolean jumpStep = step.action() == TreePathfinder.MoveAction.JUMP
                || step.action() == TreePathfinder.MoveAction.PARKOUR_JUMP;
        return jumpStep
                && agent.jumpRequestedStep == step
                && agent.jumpWasAirborne
                && grisha.onGround();
    }

    private static void rememberFailedJump(NpcAgent agent, TreePathfinder.PathStep step) {
        TreePathfinder.JumpEdge failedJump =
                new TreePathfinder.JumpEdge(step.from().immutable(), step.position().immutable());
        agent.failedJumps.add(failedJump);
        agent.jumpFailureCounts.merge(failedJump, 1, Integer::sum);
    }

    private static boolean routeHasStalled(
            NpcAgent agent, GrishaEntity grisha, BlockPos waypoint, int threshold) {
        if (grisha.tickCount - agent.routeProgressCheckTick < ROUTE_PROGRESS_INTERVAL) {
            return agent.stuckTicks >= threshold;
        }
        double dx = grisha.getX() - (waypoint.getX() + 0.5);
        double dy = grisha.getY() - waypoint.getY();
        double dz = grisha.getZ() - (waypoint.getZ() + 0.5);
        double distance = dx * dx + dy * dy + dz * dz;
        if (Double.isNaN(agent.lastRouteDistance)
                || agent.lastRouteDistance - distance > 0.04) {
            agent.stuckTicks = 0;
        } else {
            agent.stuckTicks += ROUTE_PROGRESS_INTERVAL;
        }
        agent.lastRouteDistance = distance;
        agent.routeProgressCheckTick = grisha.tickCount;
        return agent.stuckTicks >= threshold;
    }

    private static void jumpForWaypoint(
            NpcAgent agent, GrishaEntity grisha, TreePathfinder.PathStep step) {
        BlockPos waypoint = step.position();
        if (step.action() != TreePathfinder.MoveAction.JUMP
                && step.action() != TreePathfinder.MoveAction.PARKOUR_JUMP) {
            agent.jumpRequestedStep = null;
            agent.jumpWasAirborne = false;
            return;
        }

        if (agent.jumpRequestedStep == step && !grisha.onGround()) {
            agent.jumpWasAirborne = true;
            return;
        }

        double dx = waypoint.getX() - step.from().getX();
        double dz = waypoint.getZ() - step.from().getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance == 0.0) {
            return;
        }
        double offsetX = grisha.getX() - step.from().getX() - 0.5;
        double offsetZ = grisha.getZ() - step.from().getZ() - 0.5;
        double runup = (offsetX * dx + offsetZ * dz) / distance;
        double crossTrack = Math.abs(offsetX * dz - offsetZ * dx) / distance;
        TreePathfinder.JumpEdge edge = new TreePathfinder.JumpEdge(step.from(), waypoint);
        int failures = agent.jumpFailureCounts.getOrDefault(edge, 0);
        double launchWindowStart = failures == 0 ? 0.05 : failures % 2 == 1 ? -0.2 : 0.3;
        double launchWindowEnd = launchWindowStart + 0.55;
        boolean retry = agent.jumpRequestedStep == step && grisha.onGround()
                && grisha.tickCount - agent.jumpRequestedAtTick >= JUMP_RETRY_TICKS;
        if ((agent.jumpRequestedStep != step || retry)
                && runup >= launchWindowStart && runup <= launchWindowEnd && crossTrack <= 0.3
                && Math.abs(grisha.getY() - step.from().getY()) < 0.75
                && grisha.onGround()) {
            grisha.getJumpControl().jump();
            agent.jumpRequestedStep = step;
            agent.jumpWasAirborne = false;
            agent.jumpRequestedAtTick = grisha.tickCount;
        }
    }

    private static void driveWaypoint(NpcAgent agent, GrishaEntity grisha, double speed) {
        if (agent.routeIndex >= agent.route.size()) {
            haltMovement(grisha);
            return;
        }
        TreePathfinder.PathStep step = agent.route.get(agent.routeIndex);
        BlockPos waypoint = step.position();
        grisha.getMoveControl().setWantedPosition(
                waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5,
                step.action() == TreePathfinder.MoveAction.PARKOUR_JUMP
                        ? PARKOUR_JUMP_SPEED : speed);
        jumpForWaypoint(agent, grisha, step);
    }

    private static void haltMovement(GrishaEntity grisha) {
        grisha.getNavigation().stop();
        grisha.getMoveControl().setWantedPosition(
                grisha.getX(), grisha.getY(), grisha.getZ(), 0.0);
    }

    private static void updateClientView(Minecraft client, MinecraftServer server, UUID ownerId) {
        NpcAgent agent = AGENTS.get(ownerId);
        if (agent == null) {
            client.execute(() -> {
                if (client.getSingleplayerServer() == server && client.player != null
                        && client.player.getUUID().equals(ownerId)) {
                    clientView = ClientView.empty();
                }
            });
            return;
        }
        ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
        Entity entity = owner == null ? null : owner.level().getEntity(agent.entityId);
        List<ItemStack> items = new ArrayList<>(agent.inventory.getContainerSize());
        for (int i = 0; i < agent.inventory.getContainerSize(); i++) {
            items.add(agent.inventory.getItem(i).copy());
        }
        ClientView next = new ClientView(agent.entityId,
                entity instanceof GrishaEntity grisha ? grisha.getHealth() : 0.0F,
                entity instanceof GrishaEntity grisha ? grisha.getMaxHealth() : 10.0F,
                List.copyOf(items), agent.status,
                agent.manualRouteActive
                        ? agent.route.stream().map(TreePathfinder.PathStep::position).toList()
                        : List.of());
        client.execute(() -> {
            if (client.getSingleplayerServer() == server && client.player != null
                    && client.player.getUUID().equals(ownerId)) {
                clientView = next;
            }
        });
    }

    private static void beginNextStep(MinecraftServer server, NpcAgent agent) {
        ServerPlayer owner = server.getPlayerList().getPlayer(agent.ownerId);
        if (owner == null) {
            finishTask(server, agent, false, "Владелец вышел из мира.");
            return;
        }
        Entity entity = owner.level().getEntity(agent.entityId);
        if (!(entity instanceof GrishaEntity grisha) || !grisha.isAlive()) {
            finishTask(server, agent, false, "Гриша не найден. Создай его заново: //ai spawn.");
            return;
        }

        while (agent.stepIndex < agent.steps.size()) {
            AiStep step = agent.steps.get(agent.stepIndex);
            switch (step.action()) {
                case "open_inventory" -> {
                    agent.status = "Проверяю свой инвентарь.";
                    agent.stepIndex++;
                }
                case "craft" -> {
                    String failure = craft(agent.inventory, owner.level(), grisha, step.item());
                    if (failure != null) {
                        finishTask(server, agent, false, failure);
                        return;
                    }
                    agent.status = "Скрафтил: " + step.item() + ".";
                    agent.stepIndex++;
                }
                case "place_block" -> {
                    String failure = placeBlock(agent.inventory, owner.level(), grisha, step.item());
                    if (failure != null) {
                        finishTask(server, agent, false, failure);
                        return;
                    }
                    agent.status = "Поставил блок: " + step.item() + ".";
                    agent.stepIndex++;
                }
                case "gather_wood" -> {
                    if (!prepareGather(agent, owner.level(), grisha, true)) {
                        finishTask(server, agent, false, "Не нашёл доступного дерева в радиусе поиска.");
                        return;
                    }
                    agent.activity = Activity.WALKING;
                    agent.status = "Иду к дереву.";
                    return;
                }
                case "gather_stone" -> {
                    if (!hasItem(agent.inventory, stack -> stack.is(ItemTags.PICKAXES), 1)) {
                        finishTask(server, agent, false, "Для добычи камня NPC нужна кирка в его инвентаре.");
                        return;
                    }
                    if (!prepareGather(agent, owner.level(), grisha, false)) {
                        finishTask(server, agent, false, "Не нашёл доступного камня в радиусе поиска.");
                        return;
                    }
                    agent.activity = Activity.WALKING;
                    agent.status = "Иду к камню.";
                    return;
                }
                case "go_to_structure" -> {
                    BlockPos destination = findStructure(owner.level(), grisha.blockPosition(), step.item());
                    if (destination == null) {
                        finishTask(server, agent, false, "Не нашёл цель «" + step.item() + "» в области поиска.");
                        return;
                    }
                    if (!setRoute(agent, owner.level(), grisha.blockPosition(), destination, false)) {
                        finishTask(server, agent, false, "Не удалось построить маршрут к цели.");
                        return;
                    }
                    agent.targetBlocks = List.of(destination);
                    agent.targetIndex = 0;
                    agent.activity = Activity.WALKING;
                    agent.status = "Иду к " + step.item() + ".";
                    return;
                }
                default -> {
                    finishTask(server, agent, false, "Этот тип поручения NPC не поддерживается.");
                    return;
                }
            }
        }
        finishTask(server, agent, true, "Поручение выполнено.");
    }

    private static void tickTask(
            MinecraftServer server, NpcAgent agent, ServerLevel level, GrishaEntity cat) {
        if (agent.activity == Activity.WALKING) {
            BlockPos destination = agent.targetBlocks.get(agent.targetIndex);
            if (agent.routeIndex >= agent.route.size()) {
                haltMovement(cat);
                if (agent.steps.get(agent.stepIndex).action().equals("go_to_structure")) {
                    agent.stepIndex++;
                    agent.activity = Activity.IDLE;
                    beginNextStep(server, agent);
                } else {
                    agent.activity = Activity.MINING;
                    agent.miningTicks = 0;
                }
                return;
            }

            TreePathfinder.PathStep routeStep = agent.route.get(agent.routeIndex);
            if (reachedRouteStep(cat, routeStep)) {
                agent.routeIndex++;
                agent.stuckTicks = 0;
                agent.jumpRequestedStep = null;
                agent.jumpWasAirborne = false;
                agent.lastRouteDistance = Double.NaN;
                agent.routeProgressCheckTick = cat.tickCount;
                if (agent.routeIndex < agent.route.size()) {
                    driveWaypoint(agent, cat, 1.4);
                }
                return;
            }
            boolean missedJump = missedJumpLanding(agent, cat, routeStep);
            if (missedJump) {
                rememberFailedJump(agent, routeStep);
            }
            if (missedJump || routeHasStalled(agent, cat, routeStep.position(), 100)) {
                boolean wood = agent.steps.get(agent.stepIndex).action().equals("gather_wood");
                haltMovement(cat);
                if (!setRoute(agent, level, cat.blockPosition(), destination, wood)) {
                    advanceGatherTarget(server, agent, level, cat, wood);
                }
                return;
            }
            driveWaypoint(agent, cat, 1.4);
            return;
        }

        if (agent.activity != Activity.MINING) {
            return;
        }
        BlockPos target = agent.targetBlocks.get(agent.targetIndex);
        BlockState state = level.getBlockState(target);
        boolean wood = agent.steps.get(agent.stepIndex).action().equals("gather_wood");
        if (wood ? !state.is(BlockTags.LOGS) : !isStone(state)) {
            advanceGatherTarget(server, agent, level, cat, wood);
            return;
        }
        if (cat.getEyePosition().distanceToSqr(Vec3.atCenterOf(target)) > 20.25) {
            if (!setRoute(agent, level, cat.blockPosition(), target, wood)) {
                advanceGatherTarget(server, agent, level, cat, wood);
            } else {
                agent.activity = Activity.WALKING;
            }
            return;
        }
        if (++agent.miningTicks < (wood ? 12 : 30)) {
            return;
        }
        ItemStack drop = new ItemStack(wood ? state.getBlock().asItem() : Items.COBBLESTONE);
        if (!canFit(agent.inventory, drop)) {
            finishTask(server, agent, false, "Инвентарь NPC заполнен, добычу остановил.");
            return;
        }
        level.setBlock(target, Blocks.AIR.defaultBlockState(), 3);
        agent.inventory.addItem(drop);
        agent.status = wood ? "Срубил бревно (" + (agent.targetIndex + 1) + "/" + agent.targetBlocks.size() + ")."
                : "Добыл камень.";
        agent.miningTicks = 0;
        advanceGatherTarget(server, agent, level, cat, wood);
    }

    private static void advanceGatherTarget(
            MinecraftServer server, NpcAgent agent, ServerLevel level, GrishaEntity cat, boolean wood) {
        while (++agent.targetIndex < agent.targetBlocks.size()) {
            BlockPos next = agent.targetBlocks.get(agent.targetIndex);
            BlockState state = level.getBlockState(next);
            if (wood ? !state.is(BlockTags.LOGS) : !isStone(state)) {
                continue;
            }
            if (setRoute(agent, level, cat.blockPosition(), next, wood)) {
                agent.activity = Activity.WALKING;
                agent.miningTicks = 0;
                return;
            }
        }
        boolean incomplete = agent.targetBlocks.stream().anyMatch(pos -> {
            BlockState state = level.getBlockState(pos);
            return wood ? state.is(BlockTags.LOGS) : isStone(state);
        });
        if (incomplete) {
            finishTask(server, agent, false,
                    wood ? "Часть брёвен осталась недоступна, поручение остановлено."
                            : "Цель осталась недоступна, поручение остановлено.");
            return;
        }
        agent.stepIndex++;
        agent.activity = Activity.IDLE;
        beginNextStep(server, agent);
    }

    private static boolean prepareGather(NpcAgent agent, ServerLevel level, GrishaEntity cat, boolean wood) {
        List<BlockPos> candidates = findResourceCandidates(level, cat.blockPosition(), wood);
        Set<BlockPos> visited = new HashSet<>();
        for (BlockPos candidate : candidates) {
            if (wood) {
                if (!visited.add(candidate)) {
                    continue;
                }
                List<BlockPos> cluster = findWoodCluster(level, candidate);
                visited.addAll(cluster);
                for (BlockPos log : cluster) {
                    if (setRoute(agent, level, cat.blockPosition(), log, true)) {
                        agent.targetBlocks = cluster;
                        agent.targetIndex = cluster.indexOf(log);
                        agent.miningTicks = 0;
                        return true;
                    }
                }
            } else {
                List<BlockPos> nearbyStones = candidates.stream()
                        .filter(pos -> pos.distSqr(candidate) <= 144.0)
                        .toList();
                List<BlockPos> reachableStones = new ArrayList<>(3);
                for (BlockPos stone : nearbyStones) {
                    if (!TreePathfinder.findPathToBlock(level, cat.blockPosition(), stone).isEmpty()) {
                        reachableStones.add(stone);
                        if (reachableStones.size() == 3) {
                            break;
                        }
                    }
                }
                if (!reachableStones.isEmpty()
                        && setRoute(agent, level, cat.blockPosition(), reachableStones.get(0), false)) {
                    agent.targetBlocks = List.copyOf(reachableStones);
                    agent.targetIndex = 0;
                    agent.miningTicks = 0;
                    return true;
                }
            }
        }
        return false;
    }

    private static List<BlockPos> findResourceCandidates(ServerLevel level, BlockPos center, boolean wood) {
        PriorityQueue<TargetCandidate> nearest = new PriorityQueue<>(
                Comparator.comparingDouble(TargetCandidate::distance).reversed());
        int minY = Math.max(level.getMinY(), center.getY() - 32);
        int maxY = Math.min(level.getMaxY() - 1, center.getY() + 48);
        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int z = center.getZ() - SEARCH_RADIUS; z <= center.getZ() + SEARCH_RADIUS; z++) {
                int dx = x - center.getX();
                int dz = z - center.getZ();
                if (dx * dx + dz * dz > SEARCH_RADIUS * SEARCH_RADIUS
                        || !level.hasChunkAt(new BlockPos(x, center.getY(), z))) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    BlockState state = level.getBlockState(pos);
                    if ((wood && state.is(BlockTags.LOGS)) || (!wood && isStone(state))) {
                        nearest.add(new TargetCandidate(pos, center.distSqr(pos)));
                        if (nearest.size() > 96) {
                            nearest.remove();
                        }
                    }
                }
            }
        }
        return nearest.stream()
                .sorted(Comparator.comparingDouble(TargetCandidate::distance))
                .map(TargetCandidate::position)
                .toList();
    }

    private static List<BlockPos> findWoodCluster(ServerLevel level, BlockPos seed) {
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        List<BlockPos> result = new ArrayList<>();
        pending.add(seed);
        visited.add(seed);
        while (!pending.isEmpty() && result.size() < MAX_TREE_BLOCKS) {
            BlockPos current = pending.removeFirst();
            if (!level.getBlockState(current).is(BlockTags.LOGS)) {
                continue;
            }
            result.add(current);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        BlockPos next = current.offset(dx, dy, dz);
                        if (visited.add(next) && next.distManhattan(seed) <= 24
                                && level.hasChunkAt(next) && level.getBlockState(next).is(BlockTags.LOGS)) {
                            pending.addLast(next);
                        }
                    }
                }
            }
        }
        result.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY())
                .thenComparingInt(pos -> pos.distManhattan(seed)));
        return result;
    }

    private static boolean setRoute(
            NpcAgent agent, ServerLevel level, BlockPos start, BlockPos target, boolean wood) {
        if (!target.equals(agent.routeTarget)) {
            agent.failedJumps.clear();
            agent.jumpFailureCounts.clear();
            agent.routeTarget = target.immutable();
        }
        List<TreePathfinder.PathStep> path = wood
                ? TreePathfinder.findRouteToLog(level, start, target, agent.failedJumps)
                : TreePathfinder.findRouteToBlock(level, start, target, agent.failedJumps);
        if (path.isEmpty()) {
            path = wood
                    ? TreePathfinder.findRouteToLog(level, start, target)
                    : TreePathfinder.findRouteToBlock(level, start, target);
        }
        if (path.isEmpty()) {
            return false;
        }
        agent.route = List.copyOf(path);
        agent.routeIndex = 0;
        agent.jumpRequestedStep = null;
        agent.jumpWasAirborne = false;
        agent.stuckTicks = 0;
        agent.lastRouteDistance = Double.NaN;
        agent.routeProgressCheckTick = 0;
        return true;
    }

    private static BlockPos findStructure(ServerLevel level, BlockPos center, String kind) {
        if (kind.equals("crafting_table")) {
            return findNearestBlock(level, center, Blocks.CRAFTING_TABLE);
        }
        if (!kind.equals("village")) {
            return null;
        }
        List<BlockPos> beds = new ArrayList<>();
        BlockPos nearestBell = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        int minY = Math.max(level.getMinY(), center.getY() - 32);
        int maxY = Math.min(level.getMaxY() - 1, center.getY() + 48);
        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int z = center.getZ() - SEARCH_RADIUS; z <= center.getZ() + SEARCH_RADIUS; z++) {
                int dx = x - center.getX();
                int dz = z - center.getZ();
                if (dx * dx + dz * dz > SEARCH_RADIUS * SEARCH_RADIUS
                        || !level.hasChunkAt(new BlockPos(x, center.getY(), z))) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    BlockState state = level.getBlockState(pos);
                    if (state.is(Blocks.BELL)) {
                        double distance = center.distSqr(pos);
                        if (distance < nearestDistance) {
                            nearestBell = pos;
                            nearestDistance = distance;
                        }
                    } else if (state.is(BlockTags.BEDS)) {
                        beds.add(pos);
                    }
                }
            }
        }
        if (nearestBell != null) {
            return nearestBell;
        }
        return beds.stream()
                .filter(bed -> beds.stream().filter(other -> bed.distSqr(other) <= 1024.0).limit(3).count() >= 3)
                .min(Comparator.comparingDouble(center::distSqr))
                .orElse(null);
    }

    private static BlockPos findNearestBlock(ServerLevel level, BlockPos center, Block block) {
        BlockPos nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        int minY = Math.max(level.getMinY(), center.getY() - 32);
        int maxY = Math.min(level.getMaxY() - 1, center.getY() + 48);
        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int z = center.getZ() - SEARCH_RADIUS; z <= center.getZ() + SEARCH_RADIUS; z++) {
                int dx = x - center.getX();
                int dz = z - center.getZ();
                if (dx * dx + dz * dz > SEARCH_RADIUS * SEARCH_RADIUS
                        || !level.hasChunkAt(new BlockPos(x, center.getY(), z))) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (level.getBlockState(pos).is(block) && center.distSqr(pos) < nearestDistance) {
                        nearest = pos;
                        nearestDistance = center.distSqr(pos);
                    }
                }
            }
        }
        return nearest;
    }

    private static String craft(
            SimpleContainer inventory, ServerLevel level, GrishaEntity cat, String itemName) {
        ItemStack output;
        Predicate<ItemStack> material;
        int materialCount;
        switch (itemName) {
            case "planks" -> {
                int craftedLogs = 0;
                while (true) {
                    int slot = findSlot(inventory, stack -> stack.is(ItemTags.LOGS));
                    if (slot < 0) {
                        break;
                    }
                    Item plank = plankForLog(inventory.getItem(slot).getItem());
                    if (plank == Items.AIR) {
                        break;
                    }
                    ItemStack outputPlanks = new ItemStack(plank, 4);
                    if (!canFit(inventory, outputPlanks)) {
                        break;
                    }
                    inventory.getItem(slot).shrink(1);
                    clearEmptySlots(inventory);
                    inventory.addItem(outputPlanks);
                    craftedLogs++;
                }
                if (craftedLogs == 0) {
                    return "Для досок NPC нужен хотя бы один брёвно в инвентаре.";
                }
                return null;
            }
            case "sticks" -> {
                material = stack -> stack.is(ItemTags.PLANKS);
                materialCount = 2;
                output = new ItemStack(Items.STICK, 4);
            }
            case "crafting_table" -> {
                material = stack -> stack.is(ItemTags.PLANKS);
                materialCount = 4;
                output = new ItemStack(Items.CRAFTING_TABLE);
            }
            case "wooden_pickaxe" -> {
                if (!hasNearbyCraftingTable(level, cat.blockPosition())) {
                    return "Для кирки NPC нужен поставленный рядом верстак.";
                }
                material = stack -> stack.is(ItemTags.PLANKS);
                materialCount = 3;
                output = new ItemStack(Items.WOODEN_PICKAXE);
            }
            case "stone_pickaxe" -> {
                if (!hasNearbyCraftingTable(level, cat.blockPosition())) {
                    return "Для кирки NPC нужен поставленный рядом верстак.";
                }
                material = stack -> stack.is(Items.COBBLESTONE);
                materialCount = 3;
                output = new ItemStack(Items.STONE_PICKAXE);
            }
            default -> {
                return "Рецепт «" + itemName + "» не поддерживается NPC.";
            }
        }
        if (!hasItem(inventory, material, materialCount)
                || (itemName.endsWith("pickaxe") && !hasItem(inventory, stack -> stack.is(Items.STICK), 2))) {
            return "В инвентаре NPC не хватает материалов для рецепта: " + itemName + ".";
        }
        if (!canFit(inventory, output)) {
            return "В инвентаре NPC нет места для результата крафта.";
        }
        consume(inventory, material, materialCount);
        if (itemName.endsWith("pickaxe")) {
            consume(inventory, stack -> stack.is(Items.STICK), 2);
        }
        inventory.addItem(output);
        return null;
    }

    private static Item plankForLog(Item logItem) {
        Identifier key = BuiltInRegistries.ITEM.getKey(logItem);
        String path = key.getPath().replaceFirst("(_log|_wood|_stem|_hyphae)$", "_planks");
        Item plank = BuiltInRegistries.ITEM.getValue(Identifier.parse(key.getNamespace() + ":" + path));
        return plank == null ? Items.AIR : plank;
    }

    private static String placeBlock(
            SimpleContainer inventory, ServerLevel level, GrishaEntity cat, String itemName) {
        Identifier id;
        try {
            id = Identifier.parse(itemName);
        } catch (IllegalArgumentException exception) {
            return "Некорректный блок для установки: " + itemName + ".";
        }
        Item item = BuiltInRegistries.ITEM.getValue(id);
        if (!(item instanceof BlockItem blockItem)) {
            return "NPC не может поставить блок «" + itemName + "».";
        }
        int slot = findSlot(inventory, stack -> stack.is(item));
        if (slot < 0) {
            return "В инвентаре NPC нет блока «" + itemName + "».";
        }

        BlockPos base = cat.blockPosition();
        Direction facing = Direction.fromYRot(cat.getYRot());
        BlockPos[] candidates = {
                base.relative(facing), base.relative(facing).above(),
                base.relative(facing.getClockWise()), base.relative(facing.getCounterClockWise())
        };
        for (BlockPos target : candidates) {
            if (!level.getBlockState(target).getCollisionShape(level, target).isEmpty()
                    || findSupport(level, target) == null) {
                continue;
            }
            BlockState placed = blockItem.getBlock().defaultBlockState();
            if (!level.setBlock(target, placed, 3)) {
                continue;
            }
            inventory.getItem(slot).shrink(1);
            clearEmptySlots(inventory);
            return null;
        }
        return "Не нашёл место для установки блока рядом с NPC.";
    }

    private static BlockPos findSupport(ServerLevel level, BlockPos target) {
        if (!level.getBlockState(target.below()).getCollisionShape(level, target.below()).isEmpty()) {
            return target.below();
        }
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos support = target.relative(direction);
            if (!level.getBlockState(support).getCollisionShape(level, support).isEmpty()) {
                return support;
            }
        }
        return null;
    }

    private static boolean hasNearbyCraftingTable(ServerLevel level, BlockPos center) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    if (level.getBlockState(center.offset(dx, dy, dz)).is(Blocks.CRAFTING_TABLE)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isStone(BlockState state) {
        return state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE);
    }

    private static boolean hasItem(SimpleContainer inventory, Predicate<ItemStack> predicate, int count) {
        int found = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (predicate.test(stack)) {
                found += stack.getCount();
                if (found >= count) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean canFit(SimpleContainer inventory, ItemStack output) {
        int remaining = output.getCount();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack current = inventory.getItem(slot);
            if (current.isEmpty()) {
                remaining -= output.getMaxStackSize();
            } else if (ItemStack.isSameItemSameComponents(current, output)) {
                remaining -= current.getMaxStackSize() - current.getCount();
            }
            if (remaining <= 0) {
                return true;
            }
        }
        return false;
    }

    private static int findSlot(SimpleContainer inventory, Predicate<ItemStack> predicate) {
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (predicate.test(inventory.getItem(slot))) {
                return slot;
            }
        }
        return -1;
    }

    private static void consume(SimpleContainer inventory, Predicate<ItemStack> predicate, int count) {
        for (int slot = 0; slot < inventory.getContainerSize() && count > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!predicate.test(stack)) {
                continue;
            }
            int amount = Math.min(count, stack.getCount());
            stack.shrink(amount);
            count -= amount;
        }
        clearEmptySlots(inventory);
    }

    private static void clearEmptySlots(SimpleContainer inventory) {
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (inventory.getItem(slot).isEmpty()) {
                inventory.setItem(slot, ItemStack.EMPTY);
            }
        }
    }

    private static void finishTask(MinecraftServer server, NpcAgent agent, boolean success, String message) {
        ServerPlayer owner = server.getPlayerList().getPlayer(agent.ownerId);
        if (owner != null && owner.level().getEntity(agent.entityId) instanceof GrishaEntity grisha) {
            haltMovement(grisha);
        }
        agent.activity = Activity.IDLE;
        agent.steps = List.of();
        agent.stepIndex = 0;
        agent.targetBlocks = List.of();
        agent.route = List.of();
        agent.manualRouteActive = false;
        agent.manualTarget = null;
        agent.followRetryTicks = 0;
        agent.status = message;
        tell(server, agent.ownerId, message);
    }

    private static void tell(MinecraftServer server, UUID ownerId, String message) {
        ServerPlayer player = server.getPlayerList().getPlayer(ownerId);
        if (player != null) {
            player.sendSystemMessage(Component.literal(message));
        }
    }

    private enum Activity {
        IDLE,
        WALKING,
        MINING
    }

    private static final class NpcAgent {
        private final UUID ownerId;
        private final int entityId;
        private final SimpleContainer inventory = new SimpleContainer(36);
        private List<AiStep> steps = List.of();
        private List<BlockPos> targetBlocks = List.of();
        private List<TreePathfinder.PathStep> route = List.of();
        private int stepIndex;
        private int targetIndex;
        private int routeIndex;
        private TreePathfinder.PathStep jumpRequestedStep;
        private int jumpRequestedAtTick;
        private boolean jumpWasAirborne;
        private final Set<TreePathfinder.JumpEdge> failedJumps = new HashSet<>();
        private final Map<TreePathfinder.JumpEdge, Integer> jumpFailureCounts = new HashMap<>();
        private BlockPos routeTarget;
        private double lastRouteDistance = Double.NaN;
        private int routeProgressCheckTick;
        private boolean manualRouteActive;
        private BlockPos manualTarget;
        private int miningTicks;
        private int stuckTicks;
        private Activity activity = Activity.IDLE;
        private String status = "Следую за владельцем.";
        private boolean followOwner = true;
        private boolean comeToOwner;
        private int followRetryTicks;

        private NpcAgent(UUID ownerId, int entityId) {
            this.ownerId = ownerId;
            this.entityId = entityId;
        }
    }

    public record ClientView(
            int entityId,
            float health,
            float maxHealth,
            List<ItemStack> inventory,
            String status,
            List<BlockPos> route) {
        private static ClientView empty() {
            return new ClientView(-1, 0.0F, 10.0F, List.of(),
                    "Сначала создай NPC командой //ai spawn.", List.of());
        }

        private static ClientView withStatus(String status) {
            return new ClientView(-1, 0.0F, 10.0F, List.of(), status, List.of());
        }
    }

    private record TargetCandidate(BlockPos position, double distance) {
    }
}
