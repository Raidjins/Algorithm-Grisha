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
import net.minecraft.world.entity.ai.goal.FollowOwnerGoal;
import net.minecraft.world.entity.animal.feline.Cat;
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
            agent.steps = List.copyOf(steps);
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
            if (agent == null || agent.steps.isEmpty()) {
                tell(server, ownerId, "У NPC нет активного поручения.");
                return;
            }
            finishTask(server, agent, false, "Поручение остановлено.");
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
            if (existing instanceof Cat cat && cat.isAlive()) {
                tell(server, ownerId, "Твой AI-кот уже в мире.");
                return;
            }
            AGENTS.remove(ownerId);
        }

        Component displayName = Component.literal("AI Cat - " + owner.getName().getString());
        AABB nearby = owner.getBoundingBox().inflate(SEARCH_RADIUS);
        Cat existingCat = owner.level().getEntitiesOfClass(Cat.class, nearby,
                cat -> cat.isTame() && cat.isOwnedBy(owner)
                        && cat.getCustomName() != null
                        && cat.getCustomName().getString().equals(displayName.getString()))
                .stream().findFirst().orElse(null);

        Cat cat = existingCat;
        if (cat == null) {
            Entity created = BuiltInRegistries.ENTITY_TYPE
                    .getValue(Identifier.parse("minecraft:cat"))
                    .create(owner.level(), EntitySpawnReason.COMMAND);
            if (!(created instanceof Cat createdCat)) {
                tell(server, ownerId, "Не удалось создать кота-NPC.");
                return;
            }
            cat = createdCat;
            cat.setPos(owner.getX() + 1.0, owner.getY(), owner.getZ() + 1.0);
            cat.setYRot(owner.getYRot());
            cat.setXRot(0.0F);
            cat.tame(owner);
            cat.setOrderedToSit(false);
            cat.setPersistenceRequired();
            cat.setCustomName(displayName);
            cat.setCustomNameVisible(true);
            if (!owner.level().addFreshEntity(cat)) {
                tell(server, ownerId, "Не удалось добавить кота в мир.");
                return;
            }
        }

        cat.removeAllGoals(goal -> goal instanceof FollowOwnerGoal);
        cat.getGoalSelector().addGoal(6, new FollowOwnerGoal(cat, 1.0, 10.0F, 5.0F));
        NpcAgent agent = new NpcAgent(ownerId, cat.getId());
        AGENTS.put(ownerId, agent);
        tell(server, ownerId, "AI-кот появился и будет следовать за тобой. Нажми I, чтобы открыть его окно.");
    }

    private static void tickServer(MinecraftServer server) {
        for (NpcAgent agent : AGENTS.values()) {
            ServerPlayer owner = server.getPlayerList().getPlayer(agent.ownerId);
            if (owner == null) {
                continue;
            }
            ServerLevel level = owner.level();
            Entity entity = level.getEntity(agent.entityId);
            if (!(entity instanceof Cat cat) || !cat.isAlive()) {
                agent.status = "NPC не найден в загруженной области. Используй //ai spawn.";
                continue;
            }
            if (agent.followGoalSuspended != !agent.steps.isEmpty()) {
                if (!agent.steps.isEmpty()) {
                    cat.removeAllGoals(goal -> goal instanceof FollowOwnerGoal);
                } else {
                    cat.getGoalSelector().addGoal(6, new FollowOwnerGoal(cat, 1.0, 10.0F, 5.0F));
                }
                agent.followGoalSuspended = !agent.steps.isEmpty();
            }
            if (!agent.steps.isEmpty()) {
                tickTask(server, agent, level, cat);
            }
        }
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
                entity instanceof Cat cat ? cat.getHealth() : 0.0F,
                entity instanceof Cat cat ? cat.getMaxHealth() : 10.0F,
                List.copyOf(items), agent.status);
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
        if (!(entity instanceof Cat cat) || !cat.isAlive()) {
            finishTask(server, agent, false, "AI-кот не найден. Создай его заново: //ai spawn.");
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
                    String failure = craft(agent.inventory, owner.level(), cat, step.item());
                    if (failure != null) {
                        finishTask(server, agent, false, failure);
                        return;
                    }
                    agent.status = "Скрафтил: " + step.item() + ".";
                    agent.stepIndex++;
                }
                case "place_block" -> {
                    String failure = placeBlock(agent.inventory, owner.level(), cat, step.item());
                    if (failure != null) {
                        finishTask(server, agent, false, failure);
                        return;
                    }
                    agent.status = "Поставил блок: " + step.item() + ".";
                    agent.stepIndex++;
                }
                case "gather_wood" -> {
                    if (!prepareGather(agent, owner.level(), cat, true)) {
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
                    if (!prepareGather(agent, owner.level(), cat, false)) {
                        finishTask(server, agent, false, "Не нашёл доступного камня в радиусе поиска.");
                        return;
                    }
                    agent.activity = Activity.WALKING;
                    agent.status = "Иду к камню.";
                    return;
                }
                case "go_to_structure" -> {
                    BlockPos destination = findStructure(owner.level(), cat.blockPosition(), step.item());
                    if (destination == null) {
                        finishTask(server, agent, false, "Не нашёл цель «" + step.item() + "» в области поиска.");
                        return;
                    }
                    if (!setRoute(agent, owner.level(), cat.blockPosition(), destination, false)) {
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

    private static void tickTask(MinecraftServer server, NpcAgent agent, ServerLevel level, Cat cat) {
        if (agent.activity == Activity.WALKING) {
            BlockPos destination = agent.targetBlocks.get(agent.targetIndex);
            if (agent.routeIndex >= agent.route.size()) {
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

            BlockPos waypoint = agent.route.get(agent.routeIndex);
            double distance = cat.position().distanceToSqr(Vec3.atCenterOf(waypoint));
            if (distance < 1.0 && Math.abs(cat.getY() - waypoint.getY()) < 1.25) {
                agent.routeIndex++;
                agent.stuckTicks = 0;
                agent.lastPosition = cat.position();
                return;
            }
            if (agent.lastPosition != null && cat.position().distanceToSqr(agent.lastPosition) < 0.0025) {
                agent.stuckTicks++;
            } else {
                agent.stuckTicks = 0;
                agent.lastPosition = cat.position();
            }
            if (agent.stuckTicks > 100) {
                boolean wood = agent.steps.get(agent.stepIndex).action().equals("gather_wood");
                if (!setRoute(agent, level, cat.blockPosition(), destination, wood)) {
                    advanceGatherTarget(server, agent, level, cat, wood);
                }
                return;
            }
            if (cat.getNavigation().isDone()) {
                cat.getNavigation().moveTo(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5, 1.15);
            }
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
            MinecraftServer server, NpcAgent agent, ServerLevel level, Cat cat, boolean wood) {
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

    private static boolean prepareGather(NpcAgent agent, ServerLevel level, Cat cat, boolean wood) {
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
        List<BlockPos> path = wood
                ? TreePathfinder.findPath(level, start, target)
                : TreePathfinder.findPathToBlock(level, start, target);
        if (path.isEmpty()) {
            return false;
        }
        agent.route = path;
        agent.routeIndex = path.size() > 1 ? 1 : 0;
        agent.stuckTicks = 0;
        agent.lastPosition = null;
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

    private static String craft(SimpleContainer inventory, ServerLevel level, Cat cat, String itemName) {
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

    private static String placeBlock(SimpleContainer inventory, ServerLevel level, Cat cat, String itemName) {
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
        if (owner != null && owner.level().getEntity(agent.entityId) instanceof Cat cat) {
            cat.getNavigation().stop();
        }
        agent.activity = Activity.IDLE;
        agent.steps = List.of();
        agent.stepIndex = 0;
        agent.targetBlocks = List.of();
        agent.route = List.of();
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
        private List<BlockPos> route = List.of();
        private int stepIndex;
        private int targetIndex;
        private int routeIndex;
        private int miningTicks;
        private int stuckTicks;
        private Vec3 lastPosition;
        private Activity activity = Activity.IDLE;
        private String status = "Следую за владельцем.";
        private boolean followGoalSuspended;

        private NpcAgent(UUID ownerId, int entityId) {
            this.ownerId = ownerId;
            this.entityId = entityId;
        }
    }

    public record ClientView(int entityId, float health, float maxHealth, List<ItemStack> inventory, String status) {
        private static ClientView empty() {
            return new ClientView(-1, 0.0F, 10.0F, List.of(), "Сначала создай NPC командой //ai spawn.");
        }

        private static ClientView withStatus(String status) {
            return new ClientView(-1, 0.0F, 10.0F, List.of(), status);
        }
    }

    private record TargetCandidate(BlockPos position, double distance) {
    }
}
