package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.LegacyRandomSource;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;

public class JigsawPlacement {

    private static final boolean DEBUG = false;
    private static final boolean LEGACY_EMPTY_CONTINUE =
            Boolean.getBoolean("charun.legacyJigsawEmptyContinue");
    private static final boolean LEGACY_JIGSAW_PRIORITY =
            Boolean.getBoolean("charun.legacyJigsawPriority");
    private static final boolean LEGACY_JIGSAW_SCOPE =
            Boolean.getBoolean("charun.legacyJigsawScope");

    public static List<PoolElementStructurePiece> addPieces(
            StructureTemplateManager templateManager,
            String startPoolId,
            int maxDepth,
            int startX, int startY, int startZ,
            int heightmapY,
            long seed,
            java.util.function.IntBinaryOperator terrainHeightAt) {
        return addPieces(templateManager, startPoolId, maxDepth, 80,
            startX, startY, startZ, heightmapY, seed, terrainHeightAt);
    }

    /** 完整版：maxDistance = 原版 max_distance_from_center（试炼密室=116, 其余默认 80）。 */
    public static List<PoolElementStructurePiece> addPieces(
            StructureTemplateManager templateManager,
            String startPoolId,
            int maxDepth,
            int maxDistance,
            int startX, int startY, int startZ,
            int heightmapY,
            long seed,
            java.util.function.IntBinaryOperator terrainHeightAt) {
        return addPieces(templateManager, startPoolId, maxDepth, maxDistance,
            startX, startY, startZ, heightmapY, seed, terrainHeightAt, java.util.Map.of());
    }

    /** Bug15: 带 pool_aliases 的完整版(每个 start 决议一次别名映射), 地形不自适应。 */
    public static List<PoolElementStructurePiece> addPieces(
            StructureTemplateManager templateManager,
            String startPoolId,
            int maxDepth,
            int maxDistance,
            int startX, int startY, int startZ,
            int heightmapY,
            long seed,
            java.util.function.IntBinaryOperator terrainHeightAt,
            java.util.Map<String, String> poolAliases) {
        return addPieces(templateManager, startPoolId, maxDepth, maxDistance,
            startX, startY, startZ, heightmapY, seed, terrainHeightAt, poolAliases, false);
    }

    /**
     * 【修复 #19】带 {@code terrainAdaptive} 的完整版。
     *
     * <p>{@code terrainAdaptive=true} 表示该结构声明了 {@code terrain_adaptation=beard_thin}
     * （村庄 / 掠夺者前哨站）：**每个子片段的底部都要贴合它所在位置的真实地形**，
     * 而不是像刚性拼接那样一路继承父片段的 Y 平面。
     *
     * <p>为什么必须这么做：实测村庄 template_pool 里 **649 个元素全部是 rigid 投影**，
     * 于是 {@code parentRigid && childRigid} 恒为真 → {@code terrainHeightAt} 那条分支
     * **永远走不到**。结果在一个地形起伏 33 格的锚点上，234 个片段里有 206 个被压到
     * 同一个 Y（实测），即实机反馈的"村庄还是在同一平面，有的嵌地、有的浮空"。
     * 原版靠 Beardifier 在噪声阶段把地形"削平/垫高"来吸收落差，但本实现是方块后处理，
     * 且桩基逻辑只向下填、无法处理"地形高于片段"的嵌地，因此在放置阶段逐片对齐地形
     * 才是一致且可验证的做法。
     */
    public static List<PoolElementStructurePiece> addPieces(
            StructureTemplateManager templateManager,
            String startPoolId,
            int maxDepth,
            int maxDistance,
            int startX, int startY, int startZ,
            int heightmapY,
            long seed,
            java.util.function.IntBinaryOperator terrainHeightAt,
            java.util.Map<String, String> poolAliases,
            boolean terrainAdaptive) {
        return addPieces(templateManager, startPoolId, maxDepth, maxDistance,
            startX, startY, startZ, heightmapY, new LegacyRandomSource(seed), terrainHeightAt, poolAliases, terrainAdaptive, false);
    }

    public static List<PoolElementStructurePiece> addPieces(
            StructureTemplateManager templateManager,
            String startPoolId,
            int maxDepth,
            int maxDistance,
            int startX, int startY, int startZ,
            int heightmapY,
            RandomSource random,
            java.util.function.IntBinaryOperator terrainHeightAt,
            java.util.Map<String, String> poolAliases,
            boolean terrainAdaptive,
            boolean useExpansionHack) {
        Rotation rotation = Rotation.values()[random.nextInt(4)];

        StructureTemplatePool startPool = StructureTemplatePool.get(startPoolId);
        if (startPool == null || startPool.size() == 0) return null;

        StructurePoolElement startElement = startPool.getRandomTemplate(random);
        if (startElement == null || startElement == StructurePoolElement.EMPTY_SINGLETON) return null;

        PoolElementStructurePiece rootPiece = new PoolElementStructurePiece(
            startElement, startX, startY, startZ,
            startElement.getGroundLevelDelta(), rotation,
            startElement.getBoundingBox(templateManager, startX, startY, startZ, rotation));

        BoundingBox rootBB = rootPiece.getBoundingBox();
        int centerX = (rootBB.maxX + rootBB.minX) / 2;
        int centerZ = (rootBB.maxZ + rootBB.minZ) / 2;
        int targetY = heightmapY;
        int currentBottomY = rootBB.minY + rootPiece.getGroundLevelDelta();
        rootPiece.move(0, targetY - currentBottomY, 0);

        List<PoolElementStructurePiece> pieces = new ArrayList<>();
        pieces.add(rootPiece);

        if (maxDepth <= 0) return pieces;

        int minY = -64, maxY = 320;

        Scope outerScope = new Scope(null);
        outerScope.reserve(rootPiece.getBoundingBox());

        Placer placer = new Placer(templateManager, maxDepth, random, pieces, maxDistance,
                minY, maxY, heightmapY, centerX, centerZ, terrainHeightAt, poolAliases,
                terrainAdaptive, useExpansionHack);
        placer.tryPlacingChildren(rootPiece, outerScope, 0);

        while (!placer.isQueueEmpty()) {
            PieceState state = placer.pollState();
            placer.tryPlacingChildren(state.piece, state.scope, state.depth);
        }

        return pieces;
    }

    /** 兼容重载：不传地形高度函数时使用默认海平线 64（供测试与其他调用方使用）。 */
    public static List<PoolElementStructurePiece> addPieces(
            StructureTemplateManager templateManager,
            String startPoolId,
            int maxDepth,
            int startX, int startY, int startZ,
            int heightmapY,
            long seed) {
        return addPieces(templateManager, startPoolId, maxDepth, startX, startY, startZ,
                heightmapY, seed, (_x, _z) -> 64);
    }

    private static final class Scope {
        final BoundingBox bounds; // null=无限外部世界; 非null=insideParent 容器限制
        final List<BoundingBox> used = new ArrayList<>();
        Scope(BoundingBox bounds) { this.bounds = bounds; }
        boolean blocks(BoundingBox cand) {
            if (bounds != null && !bounds.contains(cand)) return true;
            for (BoundingBox eb : used) {
                if (cand.intersects(eb)) return true;
            }
            return false;
        }
        void reserve(BoundingBox b) { used.add(b); }
    }

    private static class PieceState {
        final PoolElementStructurePiece piece;
        final Scope scope;
        final int depth;
        PieceState(PoolElementStructurePiece piece, Scope scope, int depth) {
            this.piece = piece;
            this.scope = scope;
            this.depth = depth;
        }
    }

    private static class Placer {
        final StructureTemplateManager templateManager;
        final int maxDepth;
        final RandomSource random;
        final List<PoolElementStructurePiece> pieces;
        final int maxDistance;
        final int minY, maxY;
        int heightmapY; // 基准高度（根片段使用），子片段可能覆盖
        final int centerX, centerZ;
        final java.util.function.IntBinaryOperator terrainHeightAt; // (x,z) → 表面Y
        final java.util.Map<String, String> poolAliases; // Bug15: pool_aliases 决议结果
        final boolean terrainAdaptive;                  // 【#19】beard_thin: 逐片贴地
        final boolean useExpansionHack;
        final java.util.TreeMap<Integer, Queue<PieceState>> priorityQueue =
                new java.util.TreeMap<>(java.util.Collections.reverseOrder());

        void pushState(PieceState state, int priority) {
            int key = LEGACY_JIGSAW_PRIORITY ? 0 : priority;
            priorityQueue.computeIfAbsent(key, k -> new LinkedList<>()).add(state);
        }

        boolean isQueueEmpty() {
            return priorityQueue.isEmpty();
        }

        PieceState pollState() {
            var entry = priorityQueue.firstEntry();
            if (entry == null) return null;
            Queue<PieceState> q = entry.getValue();
            PieceState s = q.poll();
            if (q.isEmpty()) priorityQueue.remove(entry.getKey());
            return s;
        }

        Placer(StructureTemplateManager templateManager, int maxDepth, RandomSource random,
               List<PoolElementStructurePiece> pieces, int maxDistance, int minY, int maxY,
               int heightmapY, int centerX, int centerZ,
               java.util.function.IntBinaryOperator terrainHeightAt,
               java.util.Map<String, String> poolAliases,
               boolean terrainAdaptive, boolean useExpansionHack) {
            this.templateManager = templateManager;
            this.maxDepth = maxDepth;
            this.random = random;
            this.pieces = pieces;
            this.maxDistance = maxDistance;
            this.minY = minY;
            this.maxY = maxY;
            this.heightmapY = heightmapY;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.terrainHeightAt = terrainHeightAt;
            this.poolAliases = poolAliases;
            this.terrainAdaptive = terrainAdaptive;
            this.useExpansionHack = useExpansionHack;
        }

        void tryPlacingChildren(PoolElementStructurePiece parentPiece, Scope parentScope, int depth) {
            StructurePoolElement parentElement = parentPiece.getElement();
            int posX = parentPiece.getPositionX();
            int posY = parentPiece.getPositionY();
            int posZ = parentPiece.getPositionZ();
            Rotation parentRotation = parentPiece.getRotation();
            BoundingBox parentBB = parentPiece.getBoundingBox();
            int parentMinY = parentBB.minY;
            Scope childScope = null;

            List<JigsawBlockInfo> parentJigsaws = parentElement.getShuffledJigsawBlocks(
                templateManager, posX, posY, posZ, parentRotation, random);

            if (depth == 0 && DEBUG) {
                System.out.println("[DBG] root jigsaws to expand: " + parentJigsaws.size());
            }

            for (JigsawBlockInfo parentJigsaw : parentJigsaws) {
                String parentFront = parentJigsaw.frontFacing();
                int jigsawX = parentJigsaw.x();
                int jigsawY = parentJigsaw.y();
                int jigsawZ = parentJigsaw.z();

                int frontDx = directionDx(parentFront);
                int frontDy = directionDy(parentFront);
                int frontDz = directionDz(parentFront);
                int attachX = jigsawX + frontDx;
                int attachY = jigsawY + frontDy;
                int attachZ = jigsawZ + frontDz;

                int deltaToParentMinY = jigsawY - parentMinY;

                String poolId = parentJigsaw.pool();
                if (poolId == null) continue;
                // Bug15: 经 pool_aliases 映射(试炼密室 spawner/contents/* 等)
                String mappedPool = poolId.startsWith("minecraft:")
                    ? poolId.substring(10) : poolId;
                mappedPool = poolAliases.getOrDefault(mappedPool, mappedPool);
                StructureTemplatePool pool = StructureTemplatePool.get(mappedPool);
                if (pool == null || pool.size() == 0) continue;
                if (depth == 0 && DEBUG)
                    System.out.println("[DBG] parentJigsaw front=" + parentJigsaw.frontFacing()
                        + " target=" + parentJigsaw.target() + " pool=" + poolId + " candidates=" + pool.size()
                        + " jpos=[" + jigsawX + "," + jigsawY + "," + jigsawZ + "]"
                        + " attach=[" + attachX + "," + attachY + "," + attachZ + "]");

                StructureTemplatePool fallbackPool = StructureTemplatePool.get(pool.getFallbackPoolId());
                if (fallbackPool == null) fallbackPool = StructureTemplatePool.EMPTY;

                List<StructurePoolElement> candidates = new ArrayList<>();
                if (depth != maxDepth) {
                    candidates.addAll(pool.getShuffledTemplates(random));
                }
                candidates.addAll(fallbackPool.getShuffledTemplates(random));

                boolean placed = false;
                for (StructurePoolElement candidate : candidates) {
                    if (candidate == StructurePoolElement.EMPTY_SINGLETON) {
                        if (LEGACY_EMPTY_CONTINUE) continue;
                        break;
                    }
                    if (placed) break;

                    Rotation[] rotations;
                    if (LEGACY_JIGSAW_PRIORITY) {
                        rotations = Rotation.values();
                    } else {
                        List<Rotation> shuffledRots = new ArrayList<>(List.of(Rotation.values()));
                        java.util.Collections.shuffle(shuffledRots, new java.util.Random(random.nextLong()));
                        rotations = shuffledRots.toArray(new Rotation[0]);
                    }
                    for (Rotation childRotation : rotations) {
                        List<JigsawBlockInfo> childJigsaws = candidate.getShuffledJigsawBlocks(
                            templateManager, 0, 0, 0, childRotation, random);
                        BoundingBox childBBTemplate = candidate.getBoundingBox(
                            templateManager, 0, 0, 0, childRotation);
                        int expandMax = 0;
                        if (useExpansionHack && !LEGACY_JIGSAW_SCOPE && childBBTemplate.getSpanY() <= 16) {
                            for (JigsawBlockInfo cj : childJigsaws) {
                                String cFront = cj.frontFacing();
                                int ax = cj.x() + directionDx(cFront);
                                int ay = cj.y() + directionDy(cFront);
                                int az = cj.z() + directionDz(cFront);
                                if (!childBBTemplate.contains(ax, ay, az)) continue;
                                String cpId = cj.pool();
                                if (cpId == null) continue;
                                String cmp = cpId.startsWith("minecraft:") ? cpId.substring(10) : cpId;
                                cmp = poolAliases.getOrDefault(cmp, cmp);
                                StructureTemplatePool cPool = StructureTemplatePool.get(cmp);
                                StructureTemplatePool cFallback = cPool == null ? null : StructureTemplatePool.get(cPool.getFallbackPoolId());
                                int mh = Math.max(cPool == null ? 0 : cPool.getMaxSize(templateManager),
                                        cFallback == null ? 0 : cFallback.getMaxSize(templateManager));
                                if (mh > expandMax) expandMax = mh;
                            }
                        }
                        int cachedParentSurfaceY = Integer.MIN_VALUE;

                        for (JigsawBlockInfo childJigsaw : childJigsaws) {
                            if (!JigsawBlockInfo.canAttach(parentJigsaw, childJigsaw)) continue;

                            int childJigsawX = childJigsaw.x();
                            int childJigsawY = childJigsaw.y();
                            int childJigsawZ = childJigsaw.z();

                            int childPosX = attachX - childJigsawX;
                            int childPosY = attachY - childJigsawY;
                            int childPosZ = attachZ - childJigsawZ;

                            BoundingBox childBB = candidate.getBoundingBox(
                                templateManager, childPosX, childPosY, childPosZ, childRotation);

                            int childMinY = childBB.minY;
                            Projection parentProj = parentElement.getProjection();
                            Projection childProj = candidate.getProjection();
                            boolean parentRigid = parentProj == Projection.RIGID;
                            boolean childRigid = childProj == Projection.RIGID;

                            int adjustedY;
                            if (terrainAdaptive) {
                                // 【修复 #19】beard_thin 结构（村庄/前哨站）：子片段**底部贴合本处真实地形**。
                                // 村庄 template_pool 全是 rigid，若沿用下面的刚性分支，全部片段会塌到
                                // 父片段的同一个 Y 平面上（实测 206/234 挤在一格），在起伏地形上就
                                // 表现为"有的嵌地、有的浮空"。原版由 Beardifier 在噪声阶段吸收落差，
                                // 本实现是方块后处理，故在放置阶段逐片对齐地形。
                                // localTerrainY 是"地表顶面上方一格"，让片段地板落在这里即站在地面上。
                                int localTerrainY = terrainHeightAt.applyAsInt(childPosX, childPosZ);
                                adjustedY = localTerrainY - childJigsawY;
                                // 连接容差：与原版村庄"台阶式"接缝一致，限制单步高差，
                                // 避免极端地形把相邻房屋拉开成互不相连的孤岛。
                                int rigidY = parentMinY + deltaToParentMinY + frontDy - childJigsawY;
                                int step = adjustedY - rigidY;
                                // 【#166】单步高差限制 ±4：放宽到 ±6 实测反而让贴合率下降
                                // （(-385,-315) 73%→60%），说明 ±4 就是拐点，保持原值。
                                if (step > 4) adjustedY = rigidY + 4;
                                else if (step < -4) adjustedY = rigidY - 4;
                            } else if (parentRigid && childRigid) {
                                adjustedY = parentMinY + deltaToParentMinY + frontDy - childJigsawY;
                            } else {
                                if (LEGACY_JIGSAW_SCOPE) {
                                    int localTerrainY = terrainHeightAt.applyAsInt(childPosX, childPosZ);
                                    adjustedY = localTerrainY - childJigsawY;
                                } else {
                                    if (cachedParentSurfaceY == Integer.MIN_VALUE) {
                                        cachedParentSurfaceY = terrainHeightAt.applyAsInt(jigsawX, jigsawZ);
                                    }
                                    adjustedY = cachedParentSurfaceY - childJigsawY;
                                }
                            }

                            int moveDy = adjustedY - childMinY;
                            BoundingBox finalBB = new BoundingBox(
                                childBB.minX, childBB.minY + moveDy, childBB.minZ,
                                childBB.maxX, childBB.maxY + moveDy, childBB.maxZ);
                            if (expandMax > 0) {
                                int newMaxY = Math.max(finalBB.maxY, finalBB.minY + expandMax);
                                finalBB = new BoundingBox(finalBB.minX, finalBB.minY, finalBB.minZ,
                                        finalBB.maxX, newMaxY, finalBB.maxZ);
                            }

                            if (finalBB.minY < minY || finalBB.maxY > maxY) continue;

                            // 距结构中心（而非父片段）的曼哈顿/切比雪夫距离，限定村庄整体半径
                            int centerDistanceX = Math.max(
                                Math.abs(finalBB.minX - centerX), Math.abs(finalBB.maxX - centerX));
                            int centerDistanceZ = Math.max(
                                Math.abs(finalBB.minZ - centerZ), Math.abs(finalBB.maxZ - centerZ));
                            if (centerDistanceX > maxDistance || centerDistanceZ > maxDistance) continue;

                            // 仅当包围盒真正"重叠"（排除仅共面/相切的已连接片段）时拒绝，
                            // 否则会把正常拼接、共享一面墙的相邻片段误杀，导致村庄只剩 1 块。
                            boolean insideParent = parentBB.contains(attachX, attachY, attachZ);
                            Scope activeScope = null;
                            boolean collides = false;
                            if (LEGACY_JIGSAW_SCOPE) {
                                for (PoolElementStructurePiece existing : pieces) {
                                    if (insideParent && existing == parentPiece) continue;
                                    BoundingBox eb = existing.getBoundingBox();
                                    if (finalBB.minX < eb.maxX && finalBB.maxX > eb.minX
                                        && finalBB.minY < eb.maxY && finalBB.maxY > eb.minY
                                        && finalBB.minZ < eb.maxZ && finalBB.maxZ > eb.minZ) {
                                        collides = true;
                                        break;
                                    }
                                }
                            } else {
                                if (insideParent) {
                                    if (childScope == null) childScope = new Scope(parentBB);
                                    activeScope = childScope;
                                } else {
                                    activeScope = parentScope;
                                }
                                collides = activeScope.blocks(finalBB);
                            }
                            if (depth == 0 && DEBUG && !placed) {
                                System.out.println("[DBG]   cand=" + candidate.toString().substring(0, Math.min(60, candidate.toString().length()))
                                    + " canAttach=" + JigsawBlockInfo.canAttach(parentJigsaw, childJigsaw)
                                    + " collides=" + collides
                                    + " bb=[" + finalBB.minX + "," + finalBB.minY + "," + finalBB.minZ + "->" + finalBB.maxX + "," + finalBB.maxY + "," + finalBB.maxZ + "]"
                                    + " oob=" + (finalBB.minY < minY || finalBB.maxY > maxY)
                                    + " cj=[" + childJigsawX + "," + childJigsawY + "," + childJigsawZ + "]"
                                    + " cpos=[" + childPosX + "," + childPosY + "," + childPosZ + "]");
                            }
                            if (collides) continue;

                            int childGroundLevelDelta = childRigid
                                ? parentPiece.getGroundLevelDelta() - (deltaToParentMinY + frontDy - childJigsawY)
                                : candidate.getGroundLevelDelta();

                            // 安全上限：防止极端种子下片段数失控(试炼密室 size=20 可达数百片段)
                            if (pieces.size() >= 1024) continue;

                            PoolElementStructurePiece childPiece = new PoolElementStructurePiece(
                                candidate, childPosX, childPosY + moveDy, childPosZ,
                                childGroundLevelDelta, childRotation, finalBB);

                            pieces.add(childPiece);
                            if (activeScope != null) activeScope.reserve(finalBB);

                            parentPiece.addJunction(new JigsawJunction(
                                attachX, adjustedY - deltaToParentMinY + parentPiece.getGroundLevelDelta(),
                                attachZ, deltaToParentMinY + frontDy - childJigsawY, childProj));
                            childPiece.addJunction(new JigsawJunction(
                                jigsawX, adjustedY - childJigsawY + childGroundLevelDelta,
                                jigsawZ, -(deltaToParentMinY + frontDy - childJigsawY), parentProj));

                            if (depth + 1 <= maxDepth) {
                                pushState(new PieceState(childPiece, activeScope, depth + 1), parentJigsaw.placementPriority());
                            }
                            placed = true;
                            break;
                        }
                        if (placed) break;
                    }
                }
            }
        }
    }

    private static int directionDx(String dir) {
        return switch (dir) {
            case "east" -> 1;
            case "west" -> -1;
            default -> 0;
        };
    }

    private static int directionDy(String dir) {
        return switch (dir) {
            case "up" -> 1;
            case "down" -> -1;
            default -> 0;
        };
    }

    private static int directionDz(String dir) {
        return switch (dir) {
            case "south" -> 1;
            case "north" -> -1;
            default -> 0;
        };
    }
}
