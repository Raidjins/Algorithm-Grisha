package com.grisha.client;

import com.grisha.GrishaEntity;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Камера для «окна» меню Гриши. Пока меню открыто, камерой игрока становится невидимый маркер,
 * поставленный в мире перед Гришей. Камера целится так, чтобы Гриша оказался ровно в центре
 * прозрачного окна интерфейса и целиком помещался в него по высоте.
 */
final class GrishaViewCamera {
    /** Центр модели Гриши над уровнем ног (модель высотой 1.8 блока). */
    private static final double TARGET_HEIGHT = 0.92;
    /** На сколько блоков камера выше центра модели. */
    private static final double CAMERA_HEIGHT_OFFSET = 0.38;
    /** Смещение камеры вбок от направления взгляда Гриши (вид в три четверти). */
    private static final double SIDE_ANGLE_DEGREES = 22.0;
    /** Сколько блоков мира должно помещаться в окно по высоте (Гриша занимает примерно 70%). */
    private static final double VISIBLE_HEIGHT = 2.62;
    /** Минимальное расстояние от камеры до Гриши, если обзор перекрыт блоком. */
    private static final double MIN_DISTANCE = 1.9;
    /** Зазор между камерой и стеной, если обзор перекрыт. */
    private static final double WALL_MARGIN = 0.3;

    private final Minecraft minecraft;
    private final Marker marker;
    private Entity previousCameraEntity;
    private CameraType previousCameraType;
    private boolean hidHud;
    private boolean active;
    private boolean placed;

    GrishaViewCamera(Minecraft minecraft) {
        this.minecraft = minecraft;
        this.marker = new Marker(EntityTypes.MARKER, minecraft.level);
    }

    /** Включает камеру от третьего лица: маркер становится камерой, HUD на время меню прячется. */
    void attach() {
        if (this.active) {
            return;
        }
        this.active = true;
        this.placed = false;
        this.previousCameraType = this.minecraft.options.getCameraType();
        this.previousCameraEntity = this.minecraft.getCameraEntity();
        // Ванильная камера от третьего лица делает рейкаст и отъезжает от стен — нам нужна жёсткая позиция.
        this.minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        this.minecraft.setCameraEntity(this.marker);
        if (!this.minecraft.gui.hud.isHidden()) {
            this.minecraft.gui.hud.toggle();
            this.hidHud = true;
        }
    }

    /** Возвращает обычную камеру игрока, HUD и выбранный игроком вид. */
    void detach() {
        if (!this.active) {
            return;
        }
        this.active = false;
        if (this.previousCameraType != null) {
            this.minecraft.options.setCameraType(this.previousCameraType);
        }
        Entity restore = this.previousCameraEntity;
        if (restore == null || restore.isRemoved()) {
            restore = this.minecraft.player;
        }
        if (this.minecraft.player == null) {
            restore = null;
        }
        this.minecraft.setCameraEntity(restore);
        this.previousCameraEntity = null;
        this.previousCameraType = null;
        if (this.hidHud) {
            this.hidHud = false;
            if (this.minecraft.gui.hud.isHidden()) {
                this.minecraft.gui.hud.toggle();
            }
        }
    }

    /**
     * Пересчитывает положение и поворот камеры. Вызывается каждый клиентский тик,
     * пока меню открыто; плавность даёт интерполяция камеры между старым и новым положением.
     *
     * @param holeLeft   левый край «окна» на экране (в координатах GUI)
     * @param holeTop    верхний край «окна» на экране
     * @param holeWidth  ширина «окна»
     * @param holeHeight высота «окна»
     */
    void update(GrishaEntity grisha, int holeLeft, int holeTop, int holeWidth, int holeHeight) {
        if (!this.active || grisha == null || !grisha.isAlive() || grisha.isRemoved()) {
            return;
        }
        if (this.minecraft.level == null || this.minecraft.player == null || holeWidth <= 0 || holeHeight <= 0) {
            return;
        }
        int screenWidth = this.minecraft.getWindow().getGuiScaledWidth();
        int screenHeight = this.minecraft.getWindow().getGuiScaledHeight();
        if (screenWidth <= 0 || screenHeight <= 0) {
            return;
        }

        // Куда на экране должно попасть тело Гриши (центр «окна») в нормализованных координатах.
        double holeCenterX = holeLeft + holeWidth / 2.0;
        double holeCenterY = holeTop + holeHeight / 2.0;
        double nx = (holeCenterX / screenWidth) * 2.0 - 1.0;
        double ny = 1.0 - (holeCenterY / screenHeight) * 2.0;

        double fovDegrees = this.minecraft.gameRenderer.mainCamera().getFov();
        if (!(fovDegrees > 1.0F)) {
            fovDegrees = this.minecraft.options.fov().get();
        }
        double aspect = (double) screenWidth / (double) screenHeight;
        double tanHalfV = Math.tan(Math.toRadians(fovDegrees) / 2.0);
        double tanHalfH = tanHalfV * aspect;
        double a = nx * tanHalfH;
        double b = ny * tanHalfV;

        // Точка, на которую смотрит окно: центр модели Гриши.
        double tx = grisha.getX();
        double ty = grisha.getY() + TARGET_HEIGHT;
        double tz = grisha.getZ();

        // Направление от Гриши к камере: перед ним, чуть сбоку.
        double azimuth = Math.toRadians(grisha.getYRot() + SIDE_ANGLE_DEGREES);
        double dirX = -Math.sin(azimuth);
        double dirZ = Math.cos(azimuth);

        // Глубина вдоль оси камеры, при которой в окно по высоте помещается VISIBLE_HEIGHT блоков.
        double depth = VISIBLE_HEIGHT * screenHeight / (2.0 * tanHalfV * holeHeight);
        double wantedDistance = depth * Math.sqrt(1.0 + a * a + b * b);

        // Если между Гришей и камерой стена — пододвигаем камеру ближе.
        double distance = wantedDistance;
        Vec3 target = new Vec3(tx, ty, tz);
        Vec3 planned = new Vec3(tx + dirX * wantedDistance, ty + CAMERA_HEIGHT_OFFSET, tz + dirZ * wantedDistance);
        BlockHitResult hit = this.minecraft.level.clip(new ClipContext(
            target, planned, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this.minecraft.player));
        if (hit.getType() != HitResult.Type.MISS) {
            double hitDistance = hit.getLocation().distanceTo(target);
            distance = Mth.clamp(hitDistance - WALL_MARGIN, MIN_DISTANCE, wantedDistance);
        }

        double horizontal = Math.sqrt(Math.max(distance * distance - CAMERA_HEIGHT_OFFSET * CAMERA_HEIGHT_OFFSET, 0.04));
        double cx = tx + dirX * horizontal;
        double cy = ty + CAMERA_HEIGHT_OFFSET;
        double cz = tz + dirZ * horizontal;

        // Направление с камеры на цель.
        double vx = tx - cx;
        double vy = ty - cy;
        double vz = tz - cz;
        double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
        double d0x = vx / len;
        double d0y = vy / len;
        double d0z = vz / len;

        // Базис камеры, которая смотрит точно на цель.
        double yaw0 = Math.atan2(-d0x, d0z);
        double r0x = -Math.cos(yaw0);
        double r0z = -Math.sin(yaw0);
        // u0 = r0 x d0, где r0 = (r0x, 0, r0z).
        double u0x = -r0z * d0y;
        double u0y = r0z * d0x - r0x * d0z;
        double u0z = r0x * d0y;

        // Поворачиваем камеру так, чтобы цель ушла из центра экрана в центр «окна».
        double fx = d0x - a * r0x - b * u0x;
        double fy = d0y - b * u0y;
        double fz = d0z - a * r0z - b * u0z;
        double fl = Math.sqrt(fx * fx + fy * fy + fz * fz);
        fx /= fl;
        fy /= fl;
        fz /= fl;

        float yaw = (float) Math.toDegrees(Math.atan2(-fx, fz));
        float pitch = (float) Math.toDegrees(-Math.asin(Mth.clamp(fy, -1.0, 1.0)));

        if (!this.placed) {
            this.marker.snapTo(cx, cy, cz, yaw, pitch);
            this.placed = true;
            return;
        }

        // Старые значения — для плавной интерполяции камеры внутри тика.
        this.marker.xo = this.marker.getX();
        this.marker.yo = this.marker.getY();
        this.marker.zo = this.marker.getZ();
        this.marker.yRotO = yaw + Mth.wrapDegrees(this.marker.getYRot() - yaw);
        this.marker.xRotO = this.marker.getXRot();
        this.marker.setPos(cx, cy, cz);
        this.marker.setYRot(yaw);
        this.marker.setXRot(pitch);
    }
}
