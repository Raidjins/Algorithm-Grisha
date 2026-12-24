package com.grisha;

import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.function.IntFunction;

/**
 * Меню Гриши: его инвентарь (3x9 + хотбар) и инвентарь игрока.
 * Слоты 0..35 — инвентарь Гриши, 36..71 — инвентарь игрока.
 * Слоты игрока скрыты (не рисуются и не ловят мышь): они нужны только для переноса предметов.
 */
public class GrishaMenu extends AbstractContainerMenu {
    /** Размер инвентаря Гриши: 27 слотов хранения + 9 слотов хотбара, как у игрока. */
    public static final int GRISHA_SLOTS = 36;
    public static final int GRISHA_HOTBAR_START = 27;
    public static final int PLAYER_START = 36;
    public static final int TOTAL_SLOTS = 72;

    /** Размер окна и координаты слотов внутри него (от левого верхнего угла окна). */
    public static final int IMAGE_WIDTH = 420;
    public static final int IMAGE_HEIGHT = 222;
    /** Координаты слотов Гриши: сетка 3x9 и хотбар, справа от окна с видом на Гришу. */
    public static final int COLUMN_X = 242;
    public static final int GRISHA_GRID_Y = 42;
    public static final int GRISHA_HOTBAR_Y = 102;
    public static final int TITLE_X = 242;
    public static final int TITLE_Y = 17;

    /** Слоты игрока прячутся далеко за пределами экрана. */
    public static final int HIDDEN_SLOT_X = -10000;
    public static final int HIDDEN_SLOT_Y = -10000;

    private final Container grishaInventory;
    private final GrishaEntity grisha;

    /** Клиентский способ найти сущность по id; выставляется в GrishaModClient. */
    private static IntFunction<GrishaEntity> clientEntityResolver = id -> null;

    public static void setClientEntityResolver(IntFunction<GrishaEntity> resolver) {
        clientEntityResolver = resolver;
    }

    /** Сервер: меню для конкретного Гриши. */
    public GrishaMenu(int containerId, Inventory playerInventory, GrishaEntity grisha) {
        this(containerId, playerInventory, grisha.getInventory(), grisha);
    }

    /** Клиент: вызывается Fabric при получении пакета открытия меню. */
    public static GrishaMenu createClient(int containerId, Inventory playerInventory, GrishaMenuData data) {
        GrishaEntity grisha = clientEntityResolver.apply(data.entityId());
        if (grisha != null) {
            return new GrishaMenu(containerId, playerInventory, grisha.getInventory(), grisha);
        }
        return new GrishaMenu(containerId, playerInventory, new SimpleContainer(GRISHA_SLOTS), null);
    }

    private GrishaMenu(int containerId, Inventory playerInventory, Container grishaInventory, GrishaEntity grisha) {
        super(GrishaMod.GRISHA_MENU, containerId);
        if (grishaInventory.getContainerSize() != GRISHA_SLOTS) {
            throw new IllegalArgumentException("Grisha inventory must have " + GRISHA_SLOTS + " slots");
        }
        this.grishaInventory = grishaInventory;
        this.grisha = grisha;
        grishaInventory.startOpen(playerInventory.player);

        // Инвентарь Гриши: 3 ряда по 9 слотов.
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(grishaInventory, col + row * 9,
                    COLUMN_X + col * 18, GRISHA_GRID_Y + row * 18));
            }
        }
        // Хотбар Гриши.
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(grishaInventory, GRISHA_HOTBAR_START + col,
                COLUMN_X + col * 18, GRISHA_HOTBAR_Y));
        }
        // Инвентарь игрока: 3 ряда по 9 слотов. На экране не показывается,
        // нужен только чтобы shift-клик и перенос предметов возвращали вещи игроку.
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(playerInventory, col + row * 9 + 9,
                    HIDDEN_SLOT_X, HIDDEN_SLOT_Y));
            }
        }
        // Хотбар игрока.
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(playerInventory, col, HIDDEN_SLOT_X, HIDDEN_SLOT_Y));
        }
    }

    /** Сущность Гриши на клиенте (или на сервере); может быть null, если сущность не нашлась. */
    public GrishaEntity getGrisha() {
        return this.grisha;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack moved = ItemStack.EMPTY;
        Slot slot = this.slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stack = slot.getItem();
            moved = stack.copy();
            if (index < GRISHA_SLOTS) {
                // Из инвентаря Гриши — в инвентарь игрока.
                if (!this.moveItemStackTo(stack, PLAYER_START, TOTAL_SLOTS, true)) {
                    return ItemStack.EMPTY;
                }
            } else {
                // Из инвентаря игрока — в инвентарь Гриши.
                if (!this.moveItemStackTo(stack, 0, GRISHA_SLOTS, false)) {
                    return ItemStack.EMPTY;
                }
            }
            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
        return moved;
    }

    @Override
    public boolean stillValid(Player player) {
        // Меню открывается на любом расстоянии: проверяем только, что Гриша жив и в том же мире.
        if (this.grisha == null || !this.grisha.isAlive() || this.grisha.isRemoved()) {
            return false;
        }
        return this.grisha.level() == player.level();
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        this.grishaInventory.stopOpen(player);
    }
}
