package com.grisha;

import com.grisha.path.JumpPhysics;
import com.grisha.path.MinecraftPathWorld;
import com.grisha.path.PathGeometry;
import com.grisha.path.PathPlanner;
import com.grisha.path.RouteStep;
import com.grisha.path.Spot;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.JumpControl;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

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

    private final List<RouteStep> route = new ArrayList<>();
    /** Индекс шага, к которому Гриша сейчас идёт. route.get(0) — стартовая клетка. */
    private int routeIndex = 1;
    private Spot goal;
    private int replansLeft = MAX_REPLANS;
    private int stuckTicks = 0;
    private Vec3 stuckAnchor = Vec3.ZERO;
    /** true, пока Гриша в воздухе после отрыва в шаге-прыжке. */
    private boolean leapInFlight = false;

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
            .add(Attributes.SAFE_FALL_DISTANCE, 100.0);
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

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        this.applyDefaults();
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

    @Override
    public boolean causeFallDamage(double fallDistance, float damageMultiplier, DamageSource source) {
        // Гриша не получает урон от падения: спуски и прыжки вниз безопасны.
        this.resetFallDistance();
        return false;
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

    @Override
    protected void customServerAiStep(ServerLevel level) {
        this.setJumping(false);

        if (!this.hasRoute()) {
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
        this.setSpeed(WALK_SPEED);
        this.setZza(1.0F);
        this.setXxa(0.0F);
        this.setYya(0.0F);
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
            this.setSpeed(WALK_SPEED);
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

    private void arriveAtStep() {
        this.routeIndex++;
        if (!this.hasRoute()) {
            this.clearRoute();
        }
    }

    /** Перестраивает маршрут от текущей стоячей точки к цели или останавливается, если попытки кончились. */
    private void replanOrStop(ServerLevel level) {
        this.leapInFlight = false;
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
