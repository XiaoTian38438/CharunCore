package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.BlockStateHelper;

public final class BlockTransform {

    private BlockTransform() {}

    private static final String[] FACING_ORDER = {"north", "east", "south", "west"};
    private static final boolean LEGACY_BLOCK_TRANSFORM =
        Boolean.getBoolean("charun.legacyBlockTransform");
    private static final boolean LEGACY_PIECE_BLOCK_TRANSFORM =
        Boolean.getBoolean("charun.legacyPieceBlockTransform");

    /**
     * 按原版 {@code StructurePiece.setOrientation} 的 (rotation, mirror) 规则变换方块状态：
     * 'N' -> (NONE, NONE), 'S' -> (NONE, LEFT_RIGHT),
     * 'W' -> (CLOCKWISE_90, LEFT_RIGHT), 'E' -> (CLOCKWISE_90, NONE)。
     */
    public static int transformForPieceDir(int stateId, char dir) {
        if (stateId == 0 || LEGACY_PIECE_BLOCK_TRANSFORM) return stateId;
        return switch (dir) {
            case 'S' -> transform(stateId, Rotation.NONE, Mirror.LEFT_RIGHT);
            case 'W' -> transform(stateId, Rotation.CLOCKWISE_90, Mirror.LEFT_RIGHT);
            case 'E' -> transform(stateId, Rotation.CLOCKWISE_90, Mirror.NONE);
            default -> stateId; // 'N' -> NONE, NONE
        };
    }

    public static int transform(int stateId, Rotation rotation, Mirror mirror) {
        if (stateId == 0) return 0;
        if (rotation == Rotation.NONE && mirror == Mirror.NONE) return stateId;
        if (LEGACY_BLOCK_TRANSFORM) {
            return transformLegacy(stateId, rotation, mirror);
        }

        String name = BlockStateHelper.getName(stateId);
        if (name == null) return stateId;

        int cur = stateId;

        // 1. Vanilla StructureTemplate 顺序: 先 state.mirror(mirror), 后 .rotate(rotation)
        String facing = BlockStateHelper.getProp(cur, "facing");
        if (facing != null) {
            int dirIndex = facingIndex(facing);
            if (dirIndex >= 0) {
                // Vanilla Mirror (eev): LEFT_RIGHT 沿 Z 轴翻转 (north<->south),
                // FRONT_BACK 沿 X 轴翻转 (east<->west)
                if (mirror == Mirror.LEFT_RIGHT) {
                    if (dirIndex == 0 || dirIndex == 2) {
                        dirIndex = (dirIndex == 0) ? 2 : 0;
                        cur = mirrorStairShape(cur, true);
                    }
                } else if (mirror == Mirror.FRONT_BACK) {
                    if (dirIndex == 1 || dirIndex == 3) {
                        dirIndex = (dirIndex == 1) ? 3 : 1;
                        cur = mirrorStairShape(cur, false);
                    }
                }
                dirIndex = (dirIndex + rotation.ordinal()) & 3;
                cur = BlockStateHelper.withProp(cur, "facing", FACING_ORDER[dirIndex]);
            }
        }

        // 2. Door hinge (DoorBlock.mirror: 非 NONE 时翻转 left <-> right)
        if (mirror != Mirror.NONE) {
            String hinge = BlockStateHelper.getProp(cur, "hinge");
            if (hinge != null) {
                if ("left".equals(hinge)) cur = BlockStateHelper.withProp(cur, "hinge", "right");
                else if ("right".equals(hinge)) cur = BlockStateHelper.withProp(cur, "hinge", "left");
            }
        }

        // 3. Axis (柱/原木/玄武岩等)
        String axis = BlockStateHelper.getProp(cur, "axis");
        if (axis != null) {
            if (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) {
                String newAxis = axis.equals("x") ? "z" : axis.equals("z") ? "x" : axis;
                cur = BlockStateHelper.withProp(cur, "axis", newAxis);
            }
        }

        // 4. Rotation 0..15 (告示牌/头颅/旗帜等; vanilla Mirror.mirror(int, 16) + Rotation.rotate(int, 16))
        String rotationProp = BlockStateHelper.getProp(cur, "rotation");
        if (rotationProp != null) {
            try {
                int r = Integer.parseInt(rotationProp);
                if (mirror == Mirror.LEFT_RIGHT) {
                    r = (8 - r + 16) & 15;
                } else if (mirror == Mirror.FRONT_BACK) {
                    r = (16 - r) & 15;
                }
                r = (r + rotation.ordinal() * 4) & 15;
                cur = BlockStateHelper.withProp(cur, "rotation", String.valueOf(r));
            } catch (NumberFormatException ignored) {}
        }

        // 5. Orientation (jigsaw/crafter FrontAndTop)
        String orientation = BlockStateHelper.getProp(cur, "orientation");
        if (orientation != null) {
            cur = transformOrientation(cur, orientation, rotation, mirror);
        }

        // 6. Rail shape (BaseRailBlock.rotate/mirror)
        if (name.endsWith("rail")) {
            String shape = BlockStateHelper.getProp(cur, "shape");
            if (shape != null) {
                String next = mirrorRailShape(shape, mirror);
                next = rotateRailShape(next, rotation);
                if (!next.equals(shape)) {
                    cur = BlockStateHelper.withProp(cur, "shape", next);
                }
            }
        }

        // 7. 四向连接属性 north/east/south/west (栅栏/墙/玻璃板/藤蔓/红石线/竹/绊线)
        String n = BlockStateHelper.getProp(cur, "north");
        String e = BlockStateHelper.getProp(cur, "east");
        String s = BlockStateHelper.getProp(cur, "south");
        String w = BlockStateHelper.getProp(cur, "west");
        if (n != null || e != null || s != null || w != null) {
            cur = transformConnections(cur, new String[]{n, e, s, w}, rotation, mirror);
        }

        return cur;
    }

    /** Vanilla StairBlock.mirror (ehz): LEFT_RIGHT 交换 inner & outer, FRONT_BACK 仅交换 outer。 */
    private static int mirrorStairShape(int stateId, boolean leftRight) {
        String shape = BlockStateHelper.getProp(stateId, "shape");
        if (shape == null) return stateId;
        String mapped = switch (shape) {
            case "inner_left" -> leftRight ? "inner_right" : "inner_left";
            case "inner_right" -> leftRight ? "inner_left" : "inner_right";
            case "outer_left" -> "outer_right";
            case "outer_right" -> "outer_left";
            default -> shape;
        };
        return mapped.equals(shape) ? stateId : BlockStateHelper.withProp(stateId, "shape", mapped);
    }

    /** Vanilla BaseRailBlock.mirror (dzf). */
    private static String mirrorRailShape(String shape, Mirror mirror) {
        if (mirror == Mirror.LEFT_RIGHT) {
            return switch (shape) {
                case "ascending_north" -> "ascending_south";
                case "ascending_south" -> "ascending_north";
                case "south_east" -> "north_east";
                case "south_west" -> "north_west";
                case "north_west" -> "south_west";
                case "north_east" -> "south_east";
                default -> shape;
            };
        }
        if (mirror == Mirror.FRONT_BACK) {
            return switch (shape) {
                case "ascending_east" -> "ascending_west";
                case "ascending_west" -> "ascending_east";
                case "south_east" -> "south_west";
                case "south_west" -> "south_east";
                case "north_west" -> "north_east";
                case "north_east" -> "north_west";
                default -> shape;
            };
        }
        return shape;
    }

    /** Vanilla BaseRailBlock.rotate (dzf). */
    private static String rotateRailShape(String shape, Rotation rotation) {
        return switch (rotation) {
            case CLOCKWISE_180 -> switch (shape) {
                case "ascending_east" -> "ascending_west";
                case "ascending_west" -> "ascending_east";
                case "ascending_north" -> "ascending_south";
                case "ascending_south" -> "ascending_north";
                case "south_east" -> "north_west";
                case "south_west" -> "north_east";
                case "north_west" -> "south_east";
                case "north_east" -> "south_west";
                default -> shape;
            };
            case COUNTERCLOCKWISE_90 -> switch (shape) {
                case "north_south" -> "east_west";
                case "east_west" -> "north_south";
                case "ascending_east" -> "ascending_north";
                case "ascending_west" -> "ascending_south";
                case "ascending_north" -> "ascending_west";
                case "ascending_south" -> "ascending_east";
                case "south_east" -> "north_east";
                case "south_west" -> "south_east";
                case "north_west" -> "south_west";
                case "north_east" -> "north_west";
                default -> shape;
            };
            case CLOCKWISE_90 -> switch (shape) {
                case "north_south" -> "east_west";
                case "east_west" -> "north_south";
                case "ascending_east" -> "ascending_south";
                case "ascending_west" -> "ascending_north";
                case "ascending_north" -> "ascending_east";
                case "ascending_south" -> "ascending_west";
                case "south_east" -> "south_west";
                case "south_west" -> "north_west";
                case "north_west" -> "north_east";
                case "north_east" -> "south_east";
                default -> shape;
            };
            default -> shape;
        };
    }

    /** 红测对照路径 (-Dcharun.legacyBlockTransform=true): 保留旧早退与镜像轴错配逻辑。 */
    private static int transformLegacy(int stateId, Rotation rotation, Mirror mirror) {
        String name = BlockStateHelper.getName(stateId);
        if (name == null) return stateId;
        String facing = BlockStateHelper.getProp(stateId, "facing");
        if (facing != null) {
            int dirIndex = facingIndex(facing);
            if (dirIndex >= 0) {
                if (mirror == Mirror.LEFT_RIGHT) {
                    dirIndex = (dirIndex == 1) ? 3 : (dirIndex == 3) ? 1 : dirIndex;
                } else if (mirror == Mirror.FRONT_BACK) {
                    dirIndex = (dirIndex == 0) ? 2 : (dirIndex == 2) ? 0 : dirIndex;
                }
                dirIndex = (dirIndex + rotation.ordinal()) & 3;
                return BlockStateHelper.withProp(stateId, "facing", FACING_ORDER[dirIndex]);
            }
        }
        String axis = BlockStateHelper.getProp(stateId, "axis");
        if (axis != null) {
            if (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) {
                String newAxis = axis.equals("x") ? "z" : axis.equals("z") ? "x" : axis;
                return BlockStateHelper.withProp(stateId, "axis", newAxis);
            }
            return stateId;
        }
        String rotationProp = BlockStateHelper.getProp(stateId, "rotation");
        if (rotationProp != null) {
            try {
                int r = Integer.parseInt(rotationProp);
                r = (r + rotation.ordinal() * 4) & 15;
                return BlockStateHelper.withProp(stateId, "rotation", String.valueOf(r));
            } catch (NumberFormatException e) {
                return stateId;
            }
        }
        String orientation = BlockStateHelper.getProp(stateId, "orientation");
        if (orientation != null) {
            return transformOrientation(stateId, orientation, rotation, mirror);
        }
        String n = BlockStateHelper.getProp(stateId, "north");
        String e = BlockStateHelper.getProp(stateId, "east");
        String s = BlockStateHelper.getProp(stateId, "south");
        String w = BlockStateHelper.getProp(stateId, "west");
        if (n != null || e != null || s != null || w != null) {
            return transformConnections(stateId, new String[]{n, e, s, w}, rotation, mirror);
        }
        return stateId;
    }

    /**
     * 变换 north/east/south/west 四个连接属性。
     *
     * <p>索引约定 {@code 0=north, 1=east, 2=south, 3=west}。
     * <p>先镜像后旋转（与 vanilla {@code StructureTemplate} 的 {@code state.mirror(m).rotate(r)}、
     * 以及本类 {@code facing} 分支的顺序一致）：
     * <ul>
     *   <li>镜像 LEFT_RIGHT：north&lt;-&gt;south（east/west 不动）；</li>
     *   <li>镜像 FRONT_BACK：east&lt;-&gt;west（north/south 不动）；</li>
     *   <li>旋转：{@code 新[i] = 旧[(i + shift) mod 4]}，
     *       CW90 取 shift=-1、CW180 取 2、CCW90 取 1
     *       （推导自 {@code FenceBlock.rotate}：CW90 时 {@code NORTH = old(WEST)}）。</li>
     * </ul>
     */
    private static int transformConnections(int stateId, String[] v, Rotation rotation, Mirror mirror) {
        String[] m = switch (mirror) {
            case LEFT_RIGHT -> new String[]{v[2], v[1], v[0], v[3]};
            case FRONT_BACK -> new String[]{v[0], v[3], v[2], v[1]};
            default -> v;
        };
        int shift = switch (rotation) {
            case CLOCKWISE_90 -> -1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 1;
            default -> 0;
        };
        int r = stateId;
        String[] names = {"north", "east", "south", "west"};
        for (int i = 0; i < 4; i++) {
            if (v[i] == null) continue;                 // 该方块没有这个属性（如只连两向的变体）
            String val = m[((i + shift) % 4 + 4) % 4];
            if (val != null) r = BlockStateHelper.withProp(r, names[i], val);
        }
        return r;
    }

    private static int facingIndex(String facing) {
        for (int i = 0; i < FACING_ORDER.length; i++) {
            if (FACING_ORDER[i].equals(facing)) return i;
        }
        return -1;
    }

    private static int transformOrientation(int stateId, String orientation, Rotation rotation, Mirror mirror) {
        int us = orientation.indexOf('_');
        if (us <= 0) return stateId;
        String front = orientation.substring(0, us);
        String top = orientation.substring(us + 1);
        // 原版 FrontAndTop.rotate(Rotation)/mirror(Mirror)：front 与 top *同时* 旋转、*同时* 镜像。
        // 此前只旋转 front、只镜像 top，导致含 crafter 且带旋转/镜像的模板中朝向错误。
        // 变换顺序采用 先 mirror 后 rotate，与 vanilla StructureTemplate（state.mirror(m).rotate(r)）
        // 以及本类 facing 分支的处理顺序保持一致，确保与原版语义等价。
        front = mirrorDir(front, mirror);
        top = mirrorDir(top, mirror);
        front = rotateDir(front, rotation);
        top = rotateDir(top, rotation);
        return BlockStateHelper.withProp(stateId, "orientation", front + "_" + top);
    }

    private static String rotateDir(String dir, Rotation rotation) {
        return switch (rotation) {
            case CLOCKWISE_90 -> switch (dir) {
                case "north" -> "east";
                case "east" -> "south";
                case "south" -> "west";
                case "west" -> "north";
                default -> dir;
            };
            case COUNTERCLOCKWISE_90 -> switch (dir) {
                case "north" -> "west";
                case "west" -> "south";
                case "south" -> "east";
                case "east" -> "north";
                default -> dir;
            };
            case CLOCKWISE_180 -> switch (dir) {
                case "north" -> "south";
                case "south" -> "north";
                case "east" -> "west";
                case "west" -> "east";
                default -> dir;
            };
            default -> dir;
        };
    }

    private static String mirrorDir(String dir, Mirror mirror) {
        return switch (mirror) {
            case LEFT_RIGHT -> switch (dir) {
                case "north" -> "south";
                case "south" -> "north";
                default -> dir;
            };
            case FRONT_BACK -> switch (dir) {
                case "east" -> "west";
                case "west" -> "east";
                default -> dir;
            };
            default -> dir;
        };
    }
}
