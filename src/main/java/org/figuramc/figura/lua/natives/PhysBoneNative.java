package org.figuramc.figura.lua.natives;

import org.figuramc.figura.lua.FiguraLuaRuntime;
import org.figuramc.figura.lua.api.math.MatricesAPI;
import org.figuramc.figura.lua.api.math.VectorsAPI;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.math.vector.FiguraVec4;
import org.figuramc.figura.model.FiguraModelPart;
import org.figuramc.luaj.vm2.LuaTable;
import org.figuramc.luaj.vm2.LuaValue;
import org.figuramc.luaj.vm2.Varargs;
import org.figuramc.luaj.vm2.lib.VarArgFunction;

/**
 * physBoneAPI's physBoneRender (midRender of every physics bone, half the work of an avatar with physics hair)
 * in Java. Line by line the Lua function of the library: the same FiguraVec3/FiguraMat4 calls the Lua operators
 * and methods end up in, in the same order, so the result is the same to the last bit. Lua's "vec / n" is
 * scaled(1 / n), "a * b" of matrices is b.times(a), "-v" is scaled(-1).
 * <p>
 * Everything is read and checked before anything is written; when something is not as the library makes it the
 * call answers false and the library's own function runs instead (with its own errors).
 */
final class PhysBoneNative {
    enum Variant {
        /** angle limits clamped through math.clamp */
        LIMITS,
        /** collider blacklist per bone, once per frame per bone (the wrapper keeps renderedPhysBones) */
        BLACKLIST,
        PLAIN
    }

    private static final String HEADER = "function physBone.physBoneRender(delta, context, curPhysBoneID)\n";
    private static final String PREFIX = "local __rfn, __rfnInit = select(3, ...) ";
    private static final String CALL = "__rfn(physBone[curPhysBoneID], colliderGroups, lastestDeltaTime, lasterDeltaTime, zeroVec, physBone, __rfnLua, delta, context, curPhysBoneID)";

    /** The library with physBoneRender swapped for the wrapper; null when the text is not laid out as expected. */
    static String rewrite(String src, Variant variant) {
        int header = src.indexOf(HEADER);
        if (header < 0 || src.indexOf(HEADER, header + 1) >= 0)
            return null;
        int post = src.indexOf("\nevents.POST_RENDER", header);
        if (post < 0)
            return null;
        int end = src.lastIndexOf("end", post);
        if (end < header || !src.substring(end + 3, post).isBlank())
            return null;
        String tail = src.stripTrailing();
        if (!tail.endsWith("\nreturn physBone"))
            return null;
        int ret = tail.length() - "return physBone".length();

        String wrapper = variant == Variant.BLACKLIST
                ? " function physBone.physBoneRender(delta, context, curPhysBoneID) if client:isPaused() or (colliderGroups == nil) or renderedPhysBones[curPhysBoneID] then return end"
                  + " if " + CALL + " then renderedPhysBones[curPhysBoneID] = true else return __rfnLua(delta, context, curPhysBoneID) end end"
                : " function physBone.physBoneRender(delta, context, curPhysBoneID) if client:isPaused() or (colliderGroups == nil) then return end"
                  + " if not " + CALL + " then return __rfnLua(delta, context, curPhysBoneID) end end";

        return PREFIX + src.substring(0, header)
                + "local function __rfnLua(delta, context, curPhysBoneID)\n"
                + src.substring(header + HEADER.length(), end + 3) + wrapper
                + src.substring(end + 3, ret) + "__rfnInit(physBone) " + src.substring(ret);
    }

    private static final LuaValue PATH = LuaValue.valueOf("path"), VELOCITY = LuaValue.valueOf("velocity"),
            POS = LuaValue.valueOf("pos"), SIM_SPEED = LuaValue.valueOf("simSpeed"), MASS = LuaValue.valueOf("mass"),
            AIR_RESISTANCE = LuaValue.valueOf("airResistance"), SPRING_FORCE = LuaValue.valueOf("springForce"),
            EQUILIBRIUM = LuaValue.valueOf("equilibrium"), FORCE = LuaValue.valueOf("force"),
            GRAVITY = LuaValue.valueOf("gravity"), NODE_DENSITY = LuaValue.valueOf("nodeDensity"),
            NODE_START = LuaValue.valueOf("nodeStart"), NODE_END = LuaValue.valueOf("nodeEnd"),
            NODE_RADIUS = LuaValue.valueOf("nodeRadius"), LENGTH = LuaValue.valueOf("length"),
            BOUNCE = LuaValue.valueOf("bounce"), VEC_MOD = LuaValue.valueOf("vecMod"), ROT_MOD = LuaValue.valueOf("rotMod"),
            ROLL_MOD = LuaValue.valueOf("rollMod"), LIMITS = LuaValue.valueOf("limits"),
            COLLIDER_BLACKLIST = LuaValue.valueOf("colliderBlacklist"), NORMALS = LuaValue.valueOf("normals"),
            SIZE = LuaValue.valueOf("size"), VEC_TO_ROT = LuaValue.valueOf("vecToRot"),
            VEC_TO_ROT_MAT = LuaValue.valueOf("vecToRotMat"), MATH = LuaValue.valueOf("math"),
            WORLD_SCALE = LuaValue.valueOf("worldScale"), CLAMP = LuaValue.valueOf("clamp"), VEC = LuaValue.valueOf("vec");

    /**
     * Lua instructions the library's function takes for one bone, paid by the Java one too so instruction limits
     * hold as before: measured on the interpreter (game test natives), a base plus every node against every
     * collider face plus every child part.
     */
    static final int COST_BASE = 345, COST_FACE = 75, COST_CHILD = 70;

    private final FiguraLuaRuntime runtime;
    private final Variant variant;
    /** physBone.vecToRot / vecToRotMat as the library made them (__rfnInit at the end of the file) */
    private LuaValue vecToRot, vecToRotMat;
    private boolean ready;

    final VarArgFunction render = new VarArgFunction() {
        @Override
        public Varargs invoke(Varargs args) {
            if (!ready || !NativeLibraries.active)
                return FALSE;
            try {
                return run(args) ? TRUE : FALSE;
            } catch (org.figuramc.luaj.vm2.LuaError e) {
                throw e;
            } catch (RuntimeException e) {
                // a Java exception is not the script's fault: the library's own function runs instead
                NativeLibraries.fallbacks++;
                return FALSE;
            }
        }

        @Override
        public String tojstring() {
            return "function: builtin";
        }
    };

    final VarArgFunction init = new VarArgFunction() {
        @Override
        public Varargs invoke(Varargs args) {
            LuaValue physBone = args.arg1();
            if (physBone.istable()) {
                vecToRot = physBone.rawget(VEC_TO_ROT);
                vecToRotMat = physBone.rawget(VEC_TO_ROT_MAT);
                ready = vecToRot.isfunction() && vecToRotMat.isfunction();
            }
            return NONE;
        }

        @Override
        public String tojstring() {
            return "function: builtin";
        }
    };

    PhysBoneNative(FiguraLuaRuntime runtime, Variant variant) {
        this.runtime = runtime;
        this.variant = variant;
    }

    private static boolean number(LuaValue v) {
        return v.type() == LuaValue.TNUMBER;
    }

    private static FiguraVec3 vec3(LuaValue v) {
        return v.isuserdata() && v.touserdata() instanceof FiguraVec3 vec ? vec : null;
    }

    /** Lua's "v / d" on a vector; null where Lua throws (division by zero). */
    private static FiguraVec3 div(FiguraVec3 v, double d) {
        return d == 0 ? null : v.scaled(1 / d);
    }

    private boolean run(Varargs args) {
        LuaValue boneL = args.arg(1), groups = args.arg(2), lastestL = args.arg(3), lasterL = args.arg(4),
                zeroVec = args.arg(5), physBone = args.arg(6);
        if (!(boneL instanceof LuaTable bone) || !(groups instanceof LuaTable colliderGroups) || groups.getmetatable() != null
                || !number(lastestL) || !number(lasterL) || !physBone.istable())
            return false;
        // the library's helpers and Figura's globals as they were made: replaced ones run in Lua
        if (physBone.rawget(VEC_TO_ROT) != vecToRot || physBone.rawget(VEC_TO_ROT_MAT) != vecToRotMat)
            return false;
        LuaValue math = runtime.global(MATH);
        if (!math.istable() || runtime.global(VEC) != runtime.sandboxVec)
            return false;
        LuaValue worldScaleL = math.get(WORLD_SCALE);
        if (!number(worldScaleL))
            return false;
        double worldScale = worldScaleL.todouble();
        double lastestDeltaTime = lastestL.todouble(), lasterDeltaTime = lasterL.todouble();

        LuaValue pathL = bone.get(PATH);
        if (!pathL.isuserdata() || !(pathL.touserdata() instanceof FiguraModelPart path))
            return false;
        FiguraVec3 boneVelocity = vec3(bone.get(VELOCITY)), bonePos = vec3(bone.get(POS));
        LuaValue simSpeedL = bone.get(SIM_SPEED), massL = bone.get(MASS), airL = bone.get(AIR_RESISTANCE),
                springL = bone.get(SPRING_FORCE), gravityL = bone.get(GRAVITY), densityL = bone.get(NODE_DENSITY),
                startL = bone.get(NODE_START), endL = bone.get(NODE_END), radiusL = bone.get(NODE_RADIUS),
                lengthL = bone.get(LENGTH), bounceL = bone.get(BOUNCE), rollL = bone.get(ROLL_MOD);
        if (boneVelocity == null || bonePos == null || !number(simSpeedL) || !number(massL) || !number(airL)
                || !number(springL) || !number(gravityL) || !number(densityL) || !number(startL) || !number(endL)
                || !number(radiusL) || !number(lengthL) || !number(bounceL) || !number(rollL))
            return false;
        double simSpeed = simSpeedL.todouble(), mass = massL.todouble(), airResistanceFactor = airL.todouble(),
                springForce = springL.todouble(), gravity = gravityL.todouble(), nodeDensity = densityL.todouble(),
                nodeStart = startL.todouble(), nodeEnd = endL.todouble(), nodeRadius = radiusL.todouble(),
                length = lengthL.todouble(), bounce = bounceL.todouble(), rollMod = rollL.todouble();
        // a huge node count runs into the instruction limit in Lua; here it would not stop
        if (nodeDensity > 1000)
            return false;
        LuaValue forceL = bone.get(FORCE);
        FiguraVec3 force = vec3(forceL), rotMod = vec3(bone.get(ROT_MOD)), vecMod = vec3(bone.get(VEC_MOD));
        if (force == null || rotMod == null || vecMod == null)
            return false;
        FiguraVec3 equilibrium = null;
        if (springForce != 0 && (equilibrium = vec3(bone.get(EQUILIBRIUM))) == null)
            return false;
        double[] limits = null;
        if (variant == Variant.LIMITS) {
            LuaValue limitsL = bone.get(LIMITS);
            if (limitsL.toboolean()) {
                if (runtime.global(MATH).get(CLAMP) != runtime.sandboxClamp)
                    return false;
                limits = new double[4];
                for (int i = 0; i < 4; i++) {
                    LuaValue l = limitsL.get(i + 1);
                    if (!number(l))
                        return false;
                    limits[i] = l.todouble();
                }
            }
        }
        LuaValue blacklist = null;
        if (variant == Variant.BLACKLIST) {
            blacklist = bone.get(COLLIDER_BLACKLIST);
            if (!blacklist.istable() || blacklist.getmetatable() != null)
                return false;
        }

        // local worldPartMat = curPhysBone.path:partToWorldMatrix()
        FiguraMat4 worldPartMat = path.partToWorldMatrix();
        FiguraVec3 pendulumBase = worldPartMat.apply(null, null, null);
        if (pendulumBase.x != pendulumBase.x) {
            runtime.takeInstructions(COST_BASE / 4);
            return true;
        }
        double simMass = (simSpeed * mass) / 100;
        FiguraVec3 velocity = div(boneVelocity, lastestDeltaTime);
        if (velocity == null || (velocity = div(velocity, simMass)) == null)
            return false;

        if (airResistanceFactor != 0) {
            FiguraVec3 airResistance = velocity.scaled(-airResistanceFactor);
            FiguraVec3 add = div(airResistance.scaled(lasterDeltaTime), mass);
            if (add == null)
                return false;
            velocity = velocity.plus(add);
        }

        double massSquared = Math.pow(mass, 2);
        if (springForce != 0) {
            FiguraMat4 equilib = vecToRotMat(equilibrium.scaled(-1));
            FiguraMat4 relativeDirMat = (FiguraMat4) worldPartMat.copy().__mul(equilib.rotate(0d, -90d, 0d));
            FiguraVec3 relativeDir = relativeDirMat.applyDir(0d, 0d, -1d).normalized();
            FiguraVec3 spring = relativeDir.scaled(springForce);
            FiguraVec3 add = div(spring.scaled(lasterDeltaTime), massSquared);
            if (add == null)
                return false;
            velocity = velocity.plus(add);
        }

        if (!forceL.eq_b(zeroVec)) {
            FiguraVec3 add = div(force.scaled(lasterDeltaTime), massSquared);
            if (add == null)
                return false;
            velocity = velocity.plus(add);
        }

        FiguraVec3 gravityAdd = div(FiguraVec3.of(0, gravity, 0).scaled(lasterDeltaTime), mass);
        if (gravityAdd == null)
            return false;
        velocity = velocity.plus(gravityAdd);

        FiguraVec3 direction = bonePos.plus(velocity.scaled(lasterDeltaTime).scaled(simMass)).minus(pendulumBase).normalized();
        FiguraVec3 nodeDir = direction;
        boolean hasCollided = false;
        FiguraVec3 planeNormal = null;
        double distance = 0, colNodePos = 0;
        int faces = 0;
        for (long node = 1; node <= nodeDensity; node++) {
            double nodeLength = (nodeEnd * ((nodeEnd - nodeStart) / nodeEnd) * (node / nodeDensity) + nodeStart) / worldScale;
            FiguraVec3 nodePos = pendulumBase.plus(nodeDir.scaled(nodeLength / 16));
            LuaValue groupID = LuaValue.NIL;
            while (true) {
                Varargs nextGroup = colliderGroups.next(groupID);
                groupID = nextGroup.arg1();
                if (groupID.isnil())
                    break;
                if (blacklist != null && blacklist.get(groupID).toboolean())
                    continue;
                if (!(nextGroup.arg(2) instanceof LuaTable group) || group.getmetatable() != null)
                    return false;
                LuaValue faceKey = LuaValue.NIL;
                while (true) {
                    Varargs nextFace = group.next(faceKey);
                    faceKey = nextFace.arg1();
                    if (faceKey.isnil())
                        break;
                    LuaValue face = nextFace.arg(2);
                    if (!face.istable())
                        return false;
                    LuaValue normals = face.get(NORMALS);
                    if (!normals.istable())
                        return false;
                    FiguraVec3 normalX = vec3(normals.get(1)), normalY = vec3(normals.get(2)), normalZ = vec3(normals.get(3));
                    FiguraVec3 facePos = vec3(face.get(POS)), faceSize = vec3(face.get(SIZE));
                    if (normalX == null || normalY == null || normalZ == null || facePos == null || faceSize == null)
                        return false;
                    faces++;
                    FiguraVec3 diff = nodePos.minus(facePos);
                    double distanceX = diff.dot(normalX) / normalX.length();
                    double distanceY = diff.dot(normalY) / normalY.length();
                    double distanceZ = diff.dot(normalZ) / normalZ.length();
                    double ws = 16 * worldScale;
                    double pendulumThickness = 0 / ws;
                    FiguraVec3 size = div(FiguraVec3.of(faceSize.x, faceSize.y, faceSize.z), ws);
                    if (size == null)
                        return false;
                    double penetration = (distanceZ + pendulumThickness) / size.z;
                    double radius = nodeRadius / ws;
                    boolean isXCollided = (distanceZ - radius) <= 0 && -size.z <= distanceZ;
                    boolean isYCollided = distanceY <= penetration * size.y && (penetration * -size.y) - size.y <= distanceY && penetration >= -0.5;
                    boolean isZCollided = distanceX <= penetration * size.x && (penetration * -size.x) - size.x <= distanceX && penetration >= -0.5;
                    if (isXCollided && isYCollided && isZCollided) {
                        planeNormal = normalZ;
                        distance = distanceZ - radius;
                        hasCollided = true;
                        nodeDir = nodePos.minus(pendulumBase).normalized();
                        colNodePos = nodeLength;
                    }
                }
            }
        }

        // from here on the bone is written: nothing below can fail
        FiguraVec3 newVelocity, newPos;
        if (!hasCollided) {
            FiguraVec3 nextPos = pendulumBase.plus(direction.scaled(length / 16 / worldScale));
            newVelocity = nextPos.minus(bonePos);
            newPos = nextPos;
        } else {
            double b = bounce * 2.61;
            FiguraVec3 colNextPos = direction.scaled(colNodePos / 16 / worldScale).minus(planeNormal.scaled(distance));
            newPos = pendulumBase.plus(colNextPos.normalized().scaled(length / 16 / worldScale));
            newVelocity = velocity.minus(planeNormal.scaled(b * velocity.dot(planeNormal))).scaled(lasterDeltaTime).scaled(simMass);
        }
        if (!NativeLibraries.verify) {
            bone.set(VELOCITY, runtime.typeManager.javaToLua(newVelocity).arg1());
            bone.set(POS, runtime.typeManager.javaToLua(newPos).arg1());
        }

        FiguraVec3 relativeVec = worldPartMat.copy().invert().apply(pendulumBase.plus(newPos.minus(pendulumBase)), null, null).normalize();
        relativeVec = relativeVec.times(FiguraVec3.of(vecMod.z, vecMod.y, vecMod.x)).normalized();
        relativeVec = VectorsAPI.rotateAroundAxis(90, relativeVec, FiguraVec3.of(-1, 0, 0), null, null, null, null);
        FiguraVec3 dir = relativeVec.copy().normalize();
        double pitch = Math.toDegrees(Math.asin(-dir.y));
        double yaw = Math.toDegrees(Math.atan2(dir.x, dir.z));

        if (limits != null) {
            pitch = clamp(pitch, limits[0], limits[1]);
            yaw = clamp(yaw, limits[2], limits[3]);
        }

        int children = 0;
        java.util.List<Object[]> verifyMats = NativeLibraries.verify ? new java.util.ArrayList<>() : null;
        if (path.getVisible()) {
            FiguraVec3 parentPivot = path.getPivot();
            for (FiguraModelPart part : path.children) {
                if (!part.getVisible())
                    continue;
                String partID = part.getName();
                if (partID.equals("PB_Debug_Pivot") || partID.equals("PB_Debug_SpringForce"))
                    continue;
                children++;
                FiguraVec3 pivot = part.getPivot();
                FiguraMat4 mat = FiguraMat4.of();
                FiguraVec3 rot = part.getRot();
                FiguraVec3 negPivot = pivot.scaled(-1);
                mat.translate(negPivot.x, negPivot.y, negPivot.z);
                mat.rotateZYX(rot.x, rot.y, rot.z);
                mat.translate(pivot.x, pivot.y, pivot.z);
                FiguraVec3 negParent = parentPivot.scaled(-1);
                mat.translate(negParent.x, negParent.y, negParent.z);
                if (!partID.equals("PB_Debug_Direction") && !partID.equals("PB_Debug_NodeRadius")) {
                    mat.rotateZYX(0, 0, rotMod.z);
                    mat.rotateZYX(0, rotMod.y, 0);
                    mat.rotateZYX(rotMod.x, 0, 0);
                    mat.rotateZYX(0, rollMod, 0);
                }
                mat.rotateZYX(0, -90, 0);
                mat.rotateZYX(pitch, 0, yaw);
                mat.translate(parentPivot.x, parentPivot.y, parentPivot.z);
                if (verifyMats != null)
                    verifyMats.add(new Object[]{part, mat});
                else
                    part.setMatrix(mat);
            }
        }
        if (verifyMats != null) {
            // the library's own function on the same inputs, then the two results side by side
            args.arg(7).invoke(LuaValue.varargsOf(args.arg(8), args.arg(9), args.arg(10)));
            FiguraVec3 luaVelocity = vec3(bone.get(VELOCITY)), luaPos = vec3(bone.get(POS));
            StringBuilder diff = new StringBuilder();
            if (!newVelocity.equals(luaVelocity))
                diff.append(" velocity java ").append(newVelocity).append(" lua ").append(luaVelocity);
            if (!newPos.equals(luaPos))
                diff.append(" pos java ").append(newPos).append(" lua ").append(luaPos);
            for (Object[] pm : verifyMats) {
                FiguraMat4 lua = ((FiguraModelPart) pm[0]).customization.positionMatrix;
                if (!lua.equals((FiguraMat4) pm[1]))
                    diff.append(" matrix of ").append(((FiguraModelPart) pm[0]).name).append(" java ").append(pm[1]).append(" lua ").append(lua);
            }
            NativeLibraries.verified++;
            if (!diff.isEmpty()) {
                NativeLibraries.mismatches++;
                if (NativeLibraries.mismatches <= 5)
                    org.figuramc.figura.FiguraMod.LOGGER.warn("physBone mismatch on {} ({}): collided {}, spring {}, air {}, mass {}, pitch {}, yaw {}:{}",
                            path.name, variant, hasCollided, springForce, airResistanceFactor, mass, pitch, yaw, diff);
            }
            return true;
        }
        runtime.takeInstructions(COST_BASE + COST_FACE * faces + COST_CHILD * children);
        return true;
    }

    /** math.clamp of Figura's math.lua */
    private static double clamp(double val, double min, double max) {
        return min > max ? max : val > max ? max : val < min ? min : val;
    }

    /** physBone.vecToRotMat */
    private static FiguraMat4 vecToRotMat(FiguraVec3 vec3) {
        FiguraVec3 w = vec3.copy().normalize();
        FiguraVec3 u = FiguraVec3.of(1, 0, 0);
        if (Math.abs(u.copy().dot(w)) > 0.7)
            u = FiguraVec3.of(0, 1, 0);
        FiguraVec3 v = w.copy().cross(u);
        u = v.copy().cross(w);
        return MatricesAPI.mat4(FiguraVec4.of(u.x, u.y, u.z, 0), FiguraVec4.of(v.x, v.y, v.z, 0), FiguraVec4.of(w.x, w.y, w.z, 0), FiguraVec4.of(0, 0, 0, 1));
    }
}
