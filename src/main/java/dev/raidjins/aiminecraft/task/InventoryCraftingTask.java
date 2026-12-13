package dev.raidjins.aiminecraft.task;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Predicate;

public final class InventoryCraftingTask {
    private enum State {
        IDLE,
        WAITING_FOR_MENU,
        PLACING_INGREDIENTS,
        COLLECTING_OUTPUT
    }

    private static State state = State.IDLE;
    private static String targetItem = "";
    private static List<IngredientSlot> ingredients = List.of();
    private static int ingredientIndex;
    private static int outputWaitTicks;
    private static int menuWaitTicks;
    private static boolean useCraftingTable;
    private static boolean completedSuccessfully;

    private InventoryCraftingTask() {
    }

    public static void start(Minecraft client, String item) {
        if (client.player == null || client.level == null) {
            return;
        }
        if (state != State.IDLE) {
            tell(client, "Уже выполняется крафт.");
            return;
        }

        completedSuccessfully = false;
        targetItem = item;
        if (item.equals("wooden_pickaxe") || item.equals("stone_pickaxe")) {
            BlockPos table = findCraftingTable(client);
            if (table == null) {
                tell(client, "Для кирки нужен верстак рядом. Поставь верстак и повтори команду.");
                reset();
                return;
            }
            useCraftingTable = true;
            client.gui.setScreen(null);
            client.gameMode.useItemOn(
                    client.player,
                    InteractionHand.MAIN_HAND,
                    new BlockHitResult(
                            new Vec3(table.getX() + 0.5, table.getY() + 1.0, table.getZ() + 0.5),
                            Direction.UP,
                            table,
                            false));
            state = State.WAITING_FOR_MENU;
            tell(client, "Открываю верстак для крафта.");
            return;
        }

        ItemRecipe recipe = inventoryRecipe(item);
        if (recipe == null) {
            tell(client, "Пока не поддерживается этот рецепт.");
            reset();
            return;
        }
        ingredients = recipe.ingredients();
        ingredientIndex = 0;
        useCraftingTable = false;
        state = State.WAITING_FOR_MENU;
        client.gui.setScreen(new InventoryScreen(client.player));
        tell(client, "Открываю инвентарь для крафта.");
    }

    public static void tick(Minecraft client) {
        if (state == State.IDLE) {
            return;
        }
        if (client.player == null || client.gameMode == null || client.level == null) {
            stop(client, "Крафт отменён: инвентарь закрыт.");
            return;
        }

        AbstractContainerMenu menu = client.player.containerMenu;
        if (state == State.WAITING_FOR_MENU) {
            if (useCraftingTable && !(menu instanceof CraftingMenu)) {
                if (++menuWaitTicks > 100) {
                    stop(client, "Не удалось открыть верстак.");
                }
                return;
            }
            if (!useCraftingTable && !(menu instanceof InventoryMenu)) {
                if (++menuWaitTicks > 100) {
                    stop(client, "Не удалось открыть инвентарь.");
                }
                return;
            }
            ingredients = recipeForCurrentMenu();
            if (ingredients.isEmpty()) {
                stop(client, targetItem + " пока не поддерживается в этом интерфейсе верстака.");
                return;
            }
            ingredientIndex = 0;
            state = State.PLACING_INGREDIENTS;
            return;
        }

        if (state == State.PLACING_INGREDIENTS) {
            if (useCraftingTable && !(menu instanceof CraftingMenu)
                    || !useCraftingTable && (!(menu instanceof InventoryMenu)
                    || !(client.gui.screen() instanceof InventoryScreen))) {
                stop(client, "Окно крафта закрыто.");
                return;
            }
            if (ingredientIndex < ingredients.size()) {
                IngredientSlot ingredient = ingredients.get(ingredientIndex);
                int sourceSlot = findIngredientSlot(menu, ingredient.matches());
                if (sourceSlot < 0) {
                    stop(client, "Не хватает материалов для рецепта: " + displayName(targetItem) + ".");
                    return;
                }
                moveOneItem(client, menu, sourceSlot, ingredient.gridSlot());
                ingredientIndex++;
                return;
            }
            if (menu.getSlot(0).getItem().isEmpty()) {
                stop(client, "Из этих материалов не получается " + displayName(targetItem) + ".");
                return;
            }
            client.gameMode.handleContainerInput(
                    menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, client.player);
            outputWaitTicks = 0;
            state = State.COLLECTING_OUTPUT;
            return;
        }

        if (state == State.COLLECTING_OUTPUT && ++outputWaitTicks >= 5) {
            completedSuccessfully = true;
            tell(client, "Крафт " + displayName(targetItem) + " выполнен, если хватило материалов.");
            reset();
        }
    }

    public static boolean isActive() {
        return state != State.IDLE;
    }

    public static boolean completedSuccessfully() {
        return completedSuccessfully;
    }

    public static String getStatus() {
        if (state == State.IDLE) {
            return "Сейчас нет активного крафта.";
        }
        return "Крафчу " + displayName(targetItem) + ".";
    }

    public static void stop(Minecraft client, String message) {
        boolean wasActive = state != State.IDLE;
        reset();
        if (wasActive && message != null) {
            tell(client, message);
        }
    }

    private static List<IngredientSlot> recipeForCurrentMenu() {
        return switch (targetItem) {
            case "planks" -> inventoryRecipe(targetItem).ingredients();
            case "sticks" -> inventoryRecipe(targetItem).ingredients();
            case "crafting_table" -> inventoryRecipe(targetItem).ingredients();
            case "wooden_pickaxe" -> pickaxeRecipe(stack -> stack.is(ItemTags.PLANKS));
            case "stone_pickaxe" -> pickaxeRecipe(stack -> stack.is(Items.COBBLESTONE));
            default -> List.of();
        };
    }

    private static ItemRecipe inventoryRecipe(String item) {
        return switch (item) {
            case "planks" -> new ItemRecipe(List.of(new IngredientSlot(1, stack -> stack.is(ItemTags.LOGS))));
            case "sticks" -> new ItemRecipe(List.of(
                    new IngredientSlot(1, stack -> stack.is(ItemTags.PLANKS)),
                    new IngredientSlot(3, stack -> stack.is(ItemTags.PLANKS))));
            case "crafting_table" -> new ItemRecipe(List.of(
                    new IngredientSlot(1, stack -> stack.is(ItemTags.PLANKS)),
                    new IngredientSlot(2, stack -> stack.is(ItemTags.PLANKS)),
                    new IngredientSlot(3, stack -> stack.is(ItemTags.PLANKS)),
                    new IngredientSlot(4, stack -> stack.is(ItemTags.PLANKS))));
            default -> null;
        };
    }

    private static List<IngredientSlot> pickaxeRecipe(Predicate<ItemStack> material) {
        return List.of(
                new IngredientSlot(1, material),
                new IngredientSlot(2, material),
                new IngredientSlot(3, material),
                new IngredientSlot(5, stack -> stack.is(Items.STICK)),
                new IngredientSlot(8, stack -> stack.is(Items.STICK)));
    }

    private static int findIngredientSlot(AbstractContainerMenu menu, Predicate<ItemStack> predicate) {
        int firstPlayerSlot = menu instanceof InventoryMenu ? 9 : 10;
        int endPlayerSlot = menu instanceof InventoryMenu ? 45 : 46;
        for (int slot = firstPlayerSlot; slot < endPlayerSlot; slot++) {
            if (predicate.test(menu.getSlot(slot).getItem())) {
                return slot;
            }
        }
        return -1;
    }

    private static void moveOneItem(Minecraft client, AbstractContainerMenu menu, int sourceSlot, int gridSlot) {
        client.gameMode.handleContainerInput(
                menu.containerId, sourceSlot, 0, ContainerInput.PICKUP, client.player);
        client.gameMode.handleContainerInput(
                menu.containerId, gridSlot, 1, ContainerInput.PICKUP, client.player);
        client.gameMode.handleContainerInput(
                menu.containerId, sourceSlot, 0, ContainerInput.PICKUP, client.player);
    }

    private static BlockPos findCraftingTable(Minecraft client) {
        BlockPos center = client.player.blockPosition();
        for (int radius = 1; radius <= 4; radius++) {
            for (int x = -radius; x <= radius; x++) {
                for (int y = -2; y <= 2; y++) {
                    for (int z = -radius; z <= radius; z++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) != radius) {
                            continue;
                        }
                        BlockPos candidate = center.offset(x, y, z);
                        if (client.level.hasChunkAt(candidate)
                                && client.level.getBlockState(candidate).is(Blocks.CRAFTING_TABLE)) {
                            return candidate;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static String displayName(String item) {
        return switch (item) {
            case "planks" -> "доски";
            case "sticks" -> "палочки";
            case "crafting_table" -> "верстак";
            case "wooden_pickaxe" -> "деревянную кирку";
            case "stone_pickaxe" -> "каменную кирку";
            default -> item;
        };
    }

    private static void reset() {
        state = State.IDLE;
        targetItem = "";
        ingredients = List.of();
        ingredientIndex = 0;
        outputWaitTicks = 0;
        menuWaitTicks = 0;
        useCraftingTable = false;
    }

    private static void tell(Minecraft client, String message) {
        if (client.player != null) {
            client.player.sendSystemMessage(Component.literal(message));
        }
    }

    private record IngredientSlot(int gridSlot, Predicate<ItemStack> matches) {
    }

    private record ItemRecipe(List<IngredientSlot> ingredients) {
    }
}
