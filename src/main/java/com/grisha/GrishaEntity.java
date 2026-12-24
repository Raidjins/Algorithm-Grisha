package com.grisha;

import com.grisha.path.JumpPhysics;
import com.grisha.path.MinecraftPathWorld;
import com.grisha.path.PathGeometry;
import com.grisha.path.PathPlanner;
import com.grisha.path.RouteStep;
import com.grisha.path.Spot;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.JumpControl;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * NPC Гриша. Ванильные цели ИИ отключены: сущность сама ведёт себя по маршруту,
 * который построил {@link PathPlanner}.
 *
 * <p>Шаги WALK и DROP выполняются обычной ходьбой, а все прыжки (JUMP_UP, LEAP_*)
 * — управляемым полётом: в тик отрыва задаётся горизонтальная скорость, при которой
 * Гриша должен приземлиться ровно в центр клетки назначения, а в воздухе скорость
 * каждый тик подруливается по остатку пути и оставшемуся времени полёта.</p>
 */
public class GrishaEntity extends PathfinderMob {
    /** Горизонтальная скорость ходьбы (блоков за тик, как у игрока ~0.22). */
    private static final float WALK_SPEED = 0.22F;
    /** Доля скорости ходьбы в приседе: 30%, как у игрока, идущего на Shift. */
    private static final float CROUCH_SPEED_FACTOR = 0.3F;
    /** Радиус, с которым Гриша считается дошедшим до центра клетки при ходьбе. */
    private static final double WALK_ARRIVE_RADIUS = 0.25;
    /** Радиус приземления после спуска с края. */
    private static final double DROP_ARRIVE_RADIUS = 0.35;
    /** Радиус приземления после прыжка. */
    private static final double LEAP_ARRIVE_RADIUS = 0.4;
    /** Допуск по высоте при проверке прибытия (меньше 1/16, чтобы различать плиты и люки). */
    private static final double VERTICAL_ARRIVE = 0.03;
    /** Ограничение горизонтальной скорости при подруливании в воздухе. */
    private static final double MAX_STEER_SPEED = 0.85;
    /** Допуск «Гриша уже в центре клетки» перед прыжком. */
    private static final double CENTER_EPS = 1.0E-5;
    /** Максимальное смещение к центру клетки за один тик. */
    private static final double CENTER_STEP = 0.45;
    /** Сколько раз можно перестроить маршрут, если Гриша застрял или промахнулся. */
    private static final int MAX_REPLANS = 2;
    /** Сколько тиков без заметного продвижения считаются застреванием. */
    private static final int STUCK_CHECK_TICKS = 40;

    /** Дистанция до игрока, на которой Гриша в режиме следования останавливается. */
    private static final double FOLLOW_STOP_DISTANCE = 2.2;
    /** Дистанция до игрока, при превышении которой Гриша снова идёт за ним. */
    private static final double FOLLOW_RESUME_DISTANCE = 3.0;
    /** На сколько блоков игрок должен уйти от цели маршрута, чтобы Гриша перестроил путь. */
    private static final double FOLLOW_REPLAN_DISTANCE_SQR = 2.5 * 2.5;
    /** Пауза (тиков) перед повторной попыткой построить маршрут в режиме следования. */
    private static final int FOLLOW_RETRY_TICKS = 10;
    /** Пауза (тиков) после неудачной попытки: цель временно недостижима (например, игрок в воздухе). */
    private static final int FOLLOW_FAILURE_RETRY_TICKS = 20;
    /** Сколько ближайших стоячих точек рядом с игроком максимум проверять планировщиком. */
    private static final int MAX_FOLLOW_GOAL_ATTEMPTS = 4;
    /** Скорость поворота Гриши к игроку, когда он стоит рядом (градусов за тик). */
    private static final float FOLLOW_TURN_SPEED = 12.0F;

    /** Максимальный голод Гриши: 0..20, как у игрока (10 значков по 2 единицы). */
    public static final int MAX_HUNGER = 20;
    private static final EntityDataAccessor<Integer> DATA_HUNGER =
        SynchedEntityData.defineId(GrishaEntity.class, EntityDataSerializers.INT);

    private final List<RouteStep> route = new ArrayList<>();
    /** Индекс шага, к которому Гриша сейчас идёт. route.get(0) — стартовая клетка. */
    private int routeIndex = 1;
    private Spot goal;
    private int replansLeft = MAX_REPLANS;
    private int stuckTicks = 0;
    private Vec3 stuckAnchor = Vec3.ZERO;
    /** true, пока Гриша в воздухе после отрыва в шаге-прыжке. */
    private boolean leapInFlight = false;
    /** UUID игрока, за которым Гриша идёт в режиме следования; null — обычный режим. */
    private UUID followPlayerId;
    /** Пауза (в тиках) перед следующей попыткой построить маршрут за игроком. */
    private int followRetryCooldown;
    /** Инвентарь Гриши: 36 слотов, как у игрока (0..26 — 3x9, 27..35 — хотбар). */
    private final SimpleContainer inventory = new SimpleContainer(GrishaMenu.GRISHA_SLOTS);

    public GrishaEntity(EntityType<? extends GrishaEntity> entityType, Level level) {
        super(entityType, level);
        this.applyDefaults();

        // Отключаем ванильные контроллеры: движение задаётся только нашим маршрутом.
        this.moveControl = new MoveControl<GrishaEntity>(this) {
            @Override
            public void tick() {
            }
        };
        this.jumpControl = new JumpControl(this) {
            @Override
            public void tick() {
            }
        };
        this.lookControl = new LookControl(this) {
            @Override
            public void tick() {
            }
        };
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 20.0)
            .add(Attributes.MOVEMENT_SPEED, 0.23)
            .add(Attributes.JUMP_STRENGTH, 0.42)
            .add(Attributes.STEP_HEIGHT, 0.6)
            // Как у игрока: падение до 3 блоков безопасно, дальше наносится обычный урон.
            .add(Attributes.SAFE_FALL_DISTANCE, 3.0);
    }

    /**
     * Размеры хитбокса: стоя 0.6×1.8, в приседе 0.6×1.5 — как у игрока.
     * Приседание позволяет проходить в проёмы высотой 1.5 блока (под верхние полублоки).
     */
    @Override
    protected EntityDimensions getDefaultDimensions(Pose pose) {
        if (pose == Pose.CROUCHING) {
            return EntityDimensions.scalable(0.6F, 1.5F).withEyeHeight(1.27F);
        }
        return super.getDefaultDimensions(pose);
    }

    /**
     * Имя и постоянство. В 26.2 {@code Entity.load} безусловно затирает CustomName
     * (и сбрасывает видимость), а {@code Mob.readAdditionalSaveData} — PersistenceRequired,
     * поэтому после загрузки из NBT (в т.ч. при /summon) выставляем их заново.
     */
    private void applyDefaults() {
        this.setPersistenceRequired();
        if (!this.hasCustomName()) {
            this.setCustomName(Component.literal("Гриша"));
            this.setCustomNameVisible(true);
        }
    }

    /** Инвентарь Гриши (36 слотов); используется меню и сохраняется вместе с сущностью. */
    public SimpleContainer getInventory() {
        return this.inventory;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_HUNGER, MAX_HUNGER);
    }

    /** Голод Гриши: 0..20 (как у игрока, 2 единицы на значок еды). */
    public int getHunger() {
        return this.entityData.get(DATA_HUNGER);
    }

    public void setHunger(int hunger) {
        this.entityData.set(DATA_HUNGER, Mth.clamp(hunger, 0, MAX_HUNGER));
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        ContainerHelper.saveAllItems(output, this.inventory.getItems());
        output.putInt("Hunger", this.getHunger());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        this.inventory.clearContent();
        ContainerHelper.loadAllItems(input, this.inventory.getItems());
        this.setHunger(input.getIntOr("Hunger", MAX_HUNGER));
        this.applyDefaults();
    }

    @Override
    public void restoreFrom(Entity oldEntity) {
        // При переходе в другое измерение (портал) создаётся новая сущность:
        // переносим инвентарь и голод, чтобы ничего не терялось.
        super.restoreFrom(oldEntity);
        if (oldEntity instanceof GrishaEntity other) {
            for (int i = 0; i < this.inventory.getContainerSize(); i++) {
                this.inventory.setItem(i, other.inventory.getItem(i).copy());
            }
            this.setHunger(other.getHunger());
        }
    }

    @Override
    public void die(DamageSource source) {
        super.die(source);
        this.dropInventory();
    }

    @Override
    public void remove(RemovalReason reason) {
        // Страховка: если Гришу убрали без die() (например, discard()), вещи тоже выпадают.
        if (!this.level().isClientSide()
            && (reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED)) {
            this.dropInventory();
        }
        super.remove(reason);
    }

    /** Выбрасывает содержимое инвентаря в мир (при смерти или удалении Гриши). */
    private void dropInventory() {
        if (this.level().isClientSide() || this.inventory.isEmpty()) {
            return;
        }
        Containers.dropContents(this.level(), this, this.inventory);
        this.inventory.clearContent();
    }

    @Override
    protected void registerGoals() {
        // Намеренно пусто: никаких ванильных целей ИИ.
    }

    @Override
    public boolean requiresCustomPersistence() {
        return true;
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public void checkDespawn() {
        // Гриша не исчезает сам: ни от расстояния, ни в мирном режиме.
    }

    public boolean hasRoute() {
        return this.routeIndex < this.route.size();
    }

    /** Назначает новый маршрут (список начинается со стартовой клетки). */
    public void setRoute(List<RouteStep> newRoute, Spot newGoal) {
        this.route.clear();
        this.route.addAll(newRoute);
        this.routeIndex = 1;
        this.goal = newGoal;
        this.replansLeft = MAX_REPLANS;
        this.stuckTicks = 0;
        this.stuckAnchor = this.position();
        this.leapInFlight = false;
    }

    /** Останавливает Гришу и забывает маршрут. */
    public void clearRoute() {
        this.route.clear();
        this.routeIndex = 1;
        this.goal = null;
        this.stuckTicks = 0;
        this.replansLeft = 0;
        this.leapInFlight = false;
        this.stopMoving();
        if (this.onGround()) {
            // Гасим остаточное скольжение, чтобы остановиться точно в клетке.
            this.setDeltaMovement(0.0, this.getDeltaMovement().y, 0.0);
        }
    }

    private void stopMoving() {
        this.setZza(0.0F);
        this.setXxa(0.0F);
        this.setYya(0.0F);
        this.setSpeed(0.0F);
        this.setJumping(false);
    }

    /** Включает режим следования за игроком (стрелочка в меню быстрых действий). */
    public void startFollowing(Player player) {
        this.followPlayerId = player.getUUID();
        this.followRetryCooldown = 0;
        this.clearRoute();
    }

    /** Останавливает Гришу и выключает режим следования (крестик в меню быстрых действий). */
    public void stopFollowing() {
        this.followPlayerId = null;
        this.followRetryCooldown = 0;
        this.clearRoute();
    }

    /** Выключает режим следования, не трогая текущий маршрут (например, при команде палочкой). */
    public void cancelFollowing() {
        this.followPlayerId = null;
        this.followRetryCooldown = 0;
    }

    public boolean isFollowing() {
        return this.followPlayerId != null;
    }

    @Override
    protected void customServerAiStep(ServerLevel level) {
        this.setJumping(false);

        if (this.followPlayerId != null) {
            this.tickFollow(level);
        }

        if (!this.hasRoute()) {
            this.updateCrouch(level, null);
            this.stopMoving();
            return;
        }

        // Проверка застревания: раз в 2 секунды смотрим, сдвинулся ли Гриша (только стоя на земле).
        if (this.onGround() && !this.leapInFlight) {
            this.stuckTicks++;
            if (this.stuckTicks >= STUCK_CHECK_TICKS) {
                if (this.position().distanceToSqr(this.stuckAnchor) < 0.09) {
                    this.replanOrStop(level);
                    if (!this.hasRoute()) {
                        return;
                    }
                }
                this.stuckAnchor = this.position();
                this.stuckTicks = 0;
            }
        }

        RouteStep target = this.route.get(this.routeIndex);
        this.updateCrouch(level, target);
        switch (target.type()) {
            case WALK -> this.stepWalk(target);
            case DROP -> this.stepDrop(target, level);
            case JUMP_UP, LEAP_FLAT, LEAP_UP, LEAP_DOWN -> this.stepLeap(target, level);
        }
    }

    /** Шаг по земле в соседнюю клетку: та же высота или подъём не выше 0.6 блока. */
    private void stepWalk(RouteStep target) {
        Vec3 pos = this.position();
        double dx = target.x() + 0.5 - pos.x;
        double dz = target.z() + 0.5 - pos.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);

        if (this.onGround() && Math.abs(pos.y - target.feetY()) < VERTICAL_ARRIVE
            && horiz < WALK_ARRIVE_RADIUS) {
            this.arriveAtStep();
            return;
        }
        if (horiz < 1.0E-4) {
            this.setZza(0.0F);
            return;
        }
        this.faceHorizontally(dx, dz);
        this.setSpeed(this.walkSpeed());
        this.setZza(1.0F);
        this.setXxa(0.0F);
        this.setYya(0.0F);
    }

    /** Скорость ходьбы: в приседе 30% от обычной, как у игрока на Shift. */
    private float walkSpeed() {
        return this.isCrouching() ? WALK_SPEED * CROUCH_SPEED_FACTOR : WALK_SPEED;
    }

    /** Спуск с края: доходим до края пешком, в падении подруливаем к центру клетки приземления. */
    private void stepDrop(RouteStep target, ServerLevel level) {
        Vec3 pos = this.position();
        double dx = target.x() + 0.5 - pos.x;
        double dz = target.z() + 0.5 - pos.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        RouteStep from = this.route.get(this.routeIndex - 1);

        if (this.onGround()) {
            boolean leftSourceLevel = Math.abs(pos.y - from.feetY()) > 0.02;
            if (leftSourceLevel && Math.abs(pos.y - target.feetY()) < VERTICAL_ARRIVE
                && horiz < DROP_ARRIVE_RADIUS) {
                this.arriveAtStep();
                return;
            }
            if (leftSourceLevel && Math.abs(pos.y - target.feetY()) >= VERTICAL_ARRIVE) {
                // Приземлились на другом уровне, но не в клетке назначения — перестраиваем маршрут.
                this.replanOrStop(level);
                return;
            }
            if (horiz < 1.0E-4) {
                this.setZza(0.0F);
                return;
            }
            this.faceHorizontally(dx, dz);
            this.setSpeed(this.walkSpeed());
            this.setZza(1.0F);
            this.setXxa(0.0F);
            this.setYya(0.0F);
            return;
        }

        this.steerAirborne(target);
    }

    /**
     * Ставит Гришу точно в центр клетки, из которой начинается прыжок: планировщик
     * проверял траекторию от центра клетки, поэтому убираем накопленное смещение
     * (после шага или приземления оно может достигать 0.25–0.4 блока).
     *
     * @return true, если Гриша уже в центре клетки и можно прыгать
     */
    private boolean centerAtFromCell() {
        RouteStep from = this.route.get(this.routeIndex - 1);
        Vec3 pos = this.position();
        double dx = from.x() + 0.5 - pos.x;
        double dz = from.z() + 0.5 - pos.z;
        if (Math.abs(dx) + Math.abs(dz) < CENTER_EPS) {
            return true;
        }
        this.setSpeed(0.0F);
        this.setZza(0.0F);
        this.setXxa(0.0F);
        this.setYya(0.0F);
        this.faceHorizontally(dx, dz);
        this.setDeltaMovement(clamp(dx, CENTER_STEP), this.getDeltaMovement().y, clamp(dz, CENTER_STEP));
        return false;
    }

    /** Прыжок: отрыв с расчётной скоростью, затем подруливание к центру клетки назначения. */
    private void stepLeap(RouteStep target, ServerLevel level) {
        Vec3 pos = this.position();
        double dx = target.x() + 0.5 - pos.x;
        double dz = target.z() + 0.5 - pos.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);

        if (this.onGround()) {
            if (this.leapInFlight) {
                // Приземлились.
                this.leapInFlight = false;
                if (Math.abs(pos.y - target.feetY()) < VERTICAL_ARRIVE + 0.01
                    && horiz < LEAP_ARRIVE_RADIUS) {
                    this.arriveAtStep();
                } else {
                    // Промахнулись мимо клетки — перестраиваем маршрут от места приземления.
                    this.replanOrStop(level);
                }
                return;
            }

            RouteStep from = this.route.get(this.routeIndex - 1);
            if (Math.abs(pos.y - from.feetY()) > 0.05) {
                // Стоим не на той высоте, с которой планировался прыжок.
                this.replanOrStop(level);
                return;
            }
            if (!this.centerAtFromCell()) {
                return;
            }
            pos = this.position();
            dx = target.x() + 0.5 - pos.x;
            dz = target.z() + 0.5 - pos.z;

            // Отрыв: горизонтальная скорость = остаток пути / суммарный путь за время полёта.
            int ticks = JumpPhysics.ticksToLanding(pos.y, this.getJumpPower(), target.feetY(), this.getGravity());
            if (ticks <= 0) {
                this.replanOrStop(level);
                return;
            }
            double sum = JumpPhysics.horizontalSum(ticks);
            double vx = clamp(dx / sum, MAX_STEER_SPEED);
            double vz = clamp(dz / sum, MAX_STEER_SPEED);
            this.faceHorizontally(dx, dz);
            this.setZza(0.0F);
            this.setXxa(0.0F);
            this.setYya(0.0F);
            this.setSpeed(0.0F);
            this.setDeltaMovement(vx, 0.0, vz);
            this.jumpFromGround();
            this.leapInFlight = true;
            return;
        }

        this.steerAirborne(target);
    }

    /**
     * Подруливание в воздухе (полёт прыжка или падение): каждый тик выставляем
     * горизонтальную скорость так, чтобы за оставшиеся до приземления тики
     * пролететь ровно остаток расстояния до центра клетки назначения.
     */
    private void steerAirborne(RouteStep target) {
        Vec3 pos = this.position();
        Vec3 velocity = this.getDeltaMovement();
        double dx = target.x() + 0.5 - pos.x;
        double dz = target.z() + 0.5 - pos.z;
        int ticks = JumpPhysics.ticksToLanding(pos.y, velocity.y, target.feetY(), this.getGravity());
        if (ticks <= 0) {
            ticks = 1;
        }
        double sum = JumpPhysics.horizontalSum(ticks);
        double vx = clamp(dx / sum, MAX_STEER_SPEED);
        double vz = clamp(dz / sum, MAX_STEER_SPEED);
        this.setSpeed(0.0F);
        this.setZza(0.0F);
        this.setXxa(0.0F);
        this.setDeltaMovement(vx, velocity.y, vz);
        if (Math.abs(dx) + Math.abs(dz) > 1.0E-4) {
            this.faceHorizontally(dx, dz);
        }
    }

    /**
     * Приседает, когда стоя не помещается: в текущей точке или в клетке следующего шага
     * (проём ниже 1.8 блока, например под верхним полублоком). Когда места снова хватает,
     * встаёт. Поза синхронизируется с клиентом и меняет размеры хитбокса через
     * {@link #getDefaultDimensions(Pose)}.
     */
    private void updateCrouch(ServerLevel level, RouteStep target) {
        MinecraftPathWorld world = new MinecraftPathWorld(level);
        boolean crouch = !PathGeometry.hasHeadroom(world, this.getX(), this.getY(), this.getZ(),
            PathGeometry.STAND_HEIGHT);
        if (!crouch && target != null) {
            crouch = !PathGeometry.hasHeadroom(world, target.x() + 0.5, target.feetY(), target.z() + 0.5,
                PathGeometry.STAND_HEIGHT);
        }
        Pose pose = crouch ? Pose.CROUCHING : Pose.STANDING;
        if (this.getPose() != pose) {
            this.setPose(pose);
        }
    }

    private void arriveAtStep() {
        this.routeIndex++;
        if (!this.hasRoute()) {
            this.clearRoute();
        }
    }

    /**
     * Режим следования: Гриша идёт к игроку, а когда подошёл ближе {@link #FOLLOW_STOP_DISTANCE},
     * останавливается и поворачивается к нему. Если игрок отошёл дальше
     * {@link #FOLLOW_RESUME_DISTANCE} или сильно сместился от цели маршрута — путь строится заново.
     */
    private void tickFollow(ServerLevel level) {
        ServerPlayer target = level.getServer().getPlayerList().getPlayer(this.followPlayerId);
        if (target == null || target.level() != level || !target.isAlive() || target.isSpectator()) {
            this.stopFollowing();
            return;
        }
        if (this.followRetryCooldown > 0) {
            this.followRetryCooldown--;
        }

        double distance = this.distanceTo(target);
        if (this.hasRoute()) {
            // Подошли к игроку — останавливаемся здесь и ждём, пока он не отойдёт.
            if (this.onGround() && !this.leapInFlight && distance <= FOLLOW_STOP_DISTANCE) {
                this.clearRoute();
                this.followRetryCooldown = 0;
                return;
            }
            // Игрок ушёл в сторону от клетки, к которой вёл маршрут, — строим новый путь.
            Spot goal = this.goal;
            if (goal != null && this.followRetryCooldown <= 0 && this.onGround() && !this.leapInFlight) {
                double dx = target.getX() - goal.centerX();
                double dz = target.getZ() - goal.centerZ();
                double dy = target.getY() - goal.feetY();
                if (dx * dx + dz * dz > FOLLOW_REPLAN_DISTANCE_SQR || Math.abs(dy) > 2.0) {
                    this.planFollowRoute(level, target);
                }
            }
            return;
        }

        // Маршрута нет: рядом с игроком стоим и смотрим на него, иначе идём к нему.
        if (distance <= FOLLOW_RESUME_DISTANCE) {
            this.turnTowards(target);
            return;
        }
        if (this.followRetryCooldown <= 0 && this.onGround() && !this.leapInFlight) {
            this.planFollowRoute(level, target);
        }
    }

    /** Строит маршрут от текущей стоячей точки Гриши к ближайшей достижимой точке рядом с игроком. */
    private void planFollowRoute(ServerLevel level, ServerPlayer target) {
        MinecraftPathWorld world = new MinecraftPathWorld(level);
        Spot start = PathGeometry.findStandingSpot(world, this.getX(), this.getY(), this.getZ());
        if (start == null) {
            this.followRetryCooldown = FOLLOW_FAILURE_RETRY_TICKS;
            return;
        }
        List<Spot> candidates = followGoalCandidates(world, target);
        int attempts = 0;
        for (Spot goal : candidates) {
            if (attempts >= MAX_FOLLOW_GOAL_ATTEMPTS) {
                break;
            }
            if (goal.equals(start)) {
                continue;
            }
            attempts++;
            List<RouteStep> path = PathPlanner.findPath(world, start, goal);
            if (path != null && path.size() > 1) {
                this.setRoute(path, goal);
                this.followRetryCooldown = FOLLOW_RETRY_TICKS;
                return;
            }
        }
        this.followRetryCooldown = FOLLOW_FAILURE_RETRY_TICKS;
    }

    /**
     * Стоячие точки рядом с игроком в порядке близости: сначала клетка, где он стоит,
     * затем соседние клетки в радиусе 2 блоков и ±2 блока по высоте.
     */
    private static List<Spot> followGoalCandidates(MinecraftPathWorld world, ServerPlayer target) {
        List<Spot> ordered = new ArrayList<>();
        Set<Spot> seen = new HashSet<>();

        Spot atPlayer = PathGeometry.findStandingSpot(world, target.getX(), target.getY(), target.getZ());
        if (atPlayer != null && seen.add(atPlayer)) {
            ordered.add(atPlayer);
        }

        int px = Mth.floor(target.getX());
        int pz = Mth.floor(target.getZ());
        int baseH16 = Mth.floor(target.getY() * 16.0);
        List<Spot> around = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int[] heights = world.standingHeights(px + dx, pz + dz, baseH16 - 32, baseH16 + 32);
                for (int h16 : heights) {
                    Spot spot = Spot.at(px + dx, h16, pz + dz);
                    if (!seen.contains(spot)) {
                        around.add(spot);
                    }
                }
            }
        }
        around.sort(Comparator.comparingDouble(spot -> {
            double dx = spot.centerX() - target.getX();
            double dy = spot.feetY() - target.getY();
            double dz = spot.centerZ() - target.getZ();
            return dx * dx + dy * dy + dz * dz;
        }));
        for (Spot spot : around) {
            if (seen.add(spot)) {
                ordered.add(spot);
            }
        }
        return ordered;
    }

    /** Плавно поворачивает Гришу лицом к игроку, пока он стоит рядом. */
    private void turnTowards(Entity target) {
        double dx = target.getX() - this.getX();
        double dz = target.getZ() - this.getZ();
        if (dx * dx + dz * dz < 1.0E-4) {
            return;
        }
        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float yaw = Mth.approachDegrees(this.getYRot(), targetYaw, FOLLOW_TURN_SPEED);
        this.setYRot(yaw);
        this.setYHeadRot(yaw);
        this.setYBodyRot(yaw);
    }

    /** Перестраивает маршрут от текущей стоячей точки к цели или останавливается, если попытки кончились. */
    private void replanOrStop(ServerLevel level) {
        this.leapInFlight = false;
        if (this.followPlayerId != null) {
            // В режиме следования новый маршрут к игроку построит tickFollow (с паузой).
            this.clearRoute();
            this.followRetryCooldown = FOLLOW_RETRY_TICKS;
            return;
        }
        Spot currentGoal = this.goal;
        if (currentGoal == null || this.replansLeft <= 0) {
            this.clearRoute();
            return;
        }
        MinecraftPathWorld world = new MinecraftPathWorld(level);
        Spot start = this.onGround()
            ? PathGeometry.findStandingSpot(world, this.getX(), this.getY(), this.getZ())
            : null;
        List<RouteStep> newRoute = start == null ? null
            : PathPlanner.findPath(world, start, currentGoal);
        if (newRoute != null && newRoute.size() > 1) {
            int keepReplans = this.replansLeft - 1;
            this.setRoute(newRoute, currentGoal);
            this.replansLeft = keepReplans;
        } else {
            this.clearRoute();
        }
    }

    private void faceHorizontally(double dx, double dz) {
        // moveRelative использует YRot как направление "вперёд".
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        this.setYRot(yaw);
        this.setYHeadRot(yaw);
        this.setYBodyRot(yaw);
    }

    private static double clamp(double value, double limit) {
        if (value > limit) {
            return limit;
        }
        if (value < -limit) {
            return -limit;
        }
        return value;
    }
}
