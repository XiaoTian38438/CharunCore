package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * 临时探针：#46 洞穴相似度的**真正指标** —— 逐方块"是否为空"的一致率（交并比 IoU）。
 *
 * <p>口径要点（每一项都是踩过坑后加的）：
 * <ol>
 *   <li>逐 Y 体积不能代替 IoU：体积对、位置错是常见假象，必须逐方块比。</li>
 *   <li>只看"埋藏空气"（y &lt;= 列顶-1）：否则地表植被高度差会把 IoU 拉到 50% 以下。</li>
 *   <li><b>先验地形</b>：列顶一致率若不对，洞穴对比无意义（当前 99.79%，可放心归因雕刻器）。</li>
 *   <li><b>区分 cave_air 与 air</b>：原版雕刻器写cave_air，但噪声洞穴写 air。</li>
 * </ol>
 */
public final class ProbeCaves {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";
    /** 垂直位移扫描范围（真值 = 本项目 + shift）。 */
    private static final int SHIFT_RANGE = 24;

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        int y0 = args.length > 1 ? Integer.parseInt(args[1]) : -64;
        int y1 = args.length > 2 ? Integer.parseInt(args[2]) : 60;
        boolean carvers = args.length > 3 && Boolean.parseBoolean(args[3]);
        boolean shiftScan = args.length > 4 && Boolean.parseBoolean(args[4]);
        boolean slice = args.length > 5 && Boolean.parseBoolean(args[5]);
        // FeatureDecoration 的开关是 static final 初始化的, 必须在首次触类前设置
        System.setProperty("charun.carvers", String.valueOf(carvers));

        System.out.println("carvers=" + (carvers ? "ON" : "OFF")
            + "  chunks=" + chunks + "  y=[" + y0 + "," + y1 + ")"
            + "  shiftScan=" + shiftScan + "  slice=" + slice);

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");

        long both = 0, onlyT = 0, onlyO = 0, neither = 0;
        int fullChunks = 0, skippedNotFull = 0, skippedMissing = 0;
        long[] perYBoth = new long[512], perYOnlyT = new long[512], perYOnlyO = new long[512];
        // ★ 只看「普通 air」(排除 cave_air)：cave_air 全由**结构**写（矿井/据点/湖/刷怪房），
        //   而真值档的结构层已被证明不可信；普通 air 才是噪声洞穴/雕刻器/含水层的地盘，
        //   是可验证的那一层。这一口径才是「我方到底差多少」的可行动指标。
        long[] perYBothAir = new long[512], perYOnlyTAir = new long[512], perYOnlyOAir = new long[512];
        // ★ 「我方多挖 air」的位置上，**真值是什么方块**？用于区分
        //   含水层(水/岩浆) / 噪声洞穴(石头) / 结构(cave_air) 三类成因。

        int[] truthTop = new int[256];
        int[] oursTop = new int[256];
        long topSame = 0, topDiff = 0, topAbsSum = 0;
        int topMaxDiff = 0;
        long[][] topHist = new long[2][512];
        long[] shiftBoth = new long[SHIFT_RANGE * 2 + 1];
        long[] shiftOnly = new long[SHIFT_RANGE * 2 + 1];
        long missCaveAir = 0, missAir = 0, missOther = 0;
        int[] bandLo = {-64, -32, -8, 0, 20, 40, 200};
        int NBAND = bandLo.length - 1;
        long[][] bandCaveAir = new long[NBAND][3];
        // ★ 「我方多挖 air」的位置上，**真值是什么方块**？用于区分
        //   含水层(水/岩浆) / 噪声洞穴(石头) / 结构(cave_air) 三类成因。
        long[][] oursAirTruthIs = new long[NBAND][5];   // 0 cave_air 1 water 2 lava 3 stone/deepslate 4 other
        // ★ 过度雕刻（我方=普通air & 真值=石头/深板岩）的**逐 Y** 分布 + 样本坐标，
        //   用来区分「整段水平带」（密度偏移）与「零散斑块」（插值/噪声）。
        long[] perYAirStone = new long[512];
        long caveBottomEdge = 0, isolatedAir = 0;
        int[] sampleX = new int[24], sampleY = new int[24], sampleZ = new int[24];
        int sampleN = 0;
        long[][] bandOurs = new long[NBAND][3];
        // 逐 Y 的 cave_air 产出: cave_air 只可能由 carver 写入, 因此这个差值
        // 就是"雕刻器输出量"的直接测量, 不受噪声链/表面规则干扰。
        long[] profTruthCaveAir = new long[512];
        long[] profOursCaveAir = new long[512];
        // ★ #46 归因分离: cave_air 只可能由 carver 写入(噪声洞穴/地表写 air),
        // 所以"cave_air 逐方块 IoU"能把 carver 误差与噪声洞穴误差彻底分开。
        // 若 cave_air IoU 高而总 IoU 低 => 根因在噪声/地表链; 反之则在 carver。
        long caveBoth = 0, caveOnlyT = 0, caveOnlyO = 0;
        // ★ 3x3 混淆矩阵: 行=真值类别, 列=我方类别 (0=普通air 1=cave_air 2=固体)
        //   只有这个矩阵能区分"真·噪声洞穴误差"与"结构(cave_air)位置差异污染"。
        //   历史坑: airOnlyIou 用 max(0, onlyO-caveOnlyO) 截断, 等于把 5746 个
        //   cave_air 的惩罚全额免除 → 打印 98.96%, 而严格类型比对只有 92.7%。
        long[][] mx = new long[3][3];

        // ★ 真值档的 region 文件是 r.-1.-1 / r.-1.0，区块全在**负坐标**（x,z ∈ [-32,-1]），
        //   从 (0,0) 读会 100% 缺失（实测 skippedMissing=36、IoU=0）。起始坐标可传参覆盖。
        int baseX = args.length > 6 ? Integer.parseInt(args[6]) : -chunks;
        int baseZ = args.length > 7 ? Integer.parseInt(args[7]) : -chunks;
        for (int cx = baseX; cx < baseX + chunks; cx++) {
            for (int cz = baseZ; cz < baseZ + chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) { skippedMissing++; continue; }
                // ★★ 只统计 **full** 状态的真值区块：真值世界是**部分生成**的，
                //   外围区块只到 structure_starts / initialize_light，
                //   根本没跑到 features（结构/特征），拿它当参照会污染结论。
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) { skippedNotFull++; continue; }
                fullChunks++;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);

                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int ci = lz * 16 + lx;
                        int t = DimensionType.OVERWORLD.minY - 1;
                        int o = DimensionType.OVERWORLD.minY - 1;
                        for (int y = y1 - 1; y >= y0; y--) {
                            int[] sec = truth.get(y >> 4);
                            if (sec != null && !isAir(sec[((y & 15) << 8) | (lz << 4) | lx])) {
                                t = y;
                                break;
                            }
                        }
                        for (int y = y1 - 1; y >= y0; y--) {
                            if (!isAir(ours.getBlock(lx, y, lz))) { o = y; break; }
                        }
                        truthTop[ci] = t;
                        oursTop[ci] = o;
                        if (t == o) topSame++; else { topDiff++; topAbsSum += Math.abs(t - o);
                            topMaxDiff = Math.max(topMaxDiff, Math.abs(t - o)); }
                        topHist[0][t - DimensionType.OVERWORLD.minY]++;
                        topHist[1][o - DimensionType.OVERWORLD.minY]++;
                    }
                }

                for (int y = y0; y < y1; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    int yi = y - DimensionType.OVERWORLD.minY;
                    int band = bandOf(y, bandLo);
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int ci = lz * 16 + lx;
                            if (y > truthTop[ci] - 1 || y > oursTop[ci] - 1) continue;
                            int idx = ((y & 15) << 8) | (lz << 4) | lx;
                            int tstate = sec[idx];
                            if (isCaveAir(tstate)) profTruthCaveAir[yi]++;
                            if (isCaveAir(ours.getBlock(lx, y, lz))) profOursCaveAir[yi]++;
                            boolean tcv = isCaveAir(tstate);
                            boolean ocv = isCaveAir(ours.getBlock(lx, y, lz));
                            if (tcv && ocv) caveBoth++;
                            else if (tcv) caveOnlyT++;
                            else if (ocv) caveOnlyO++;
                            boolean ta = isAir(tstate);
                            boolean oa = isAir(ours.getBlock(lx, y, lz));
                            // 3x3 矩阵填充(每方块只数一次)
                            int tCls = isCaveAir(tstate) ? 1 : isPlainAir(tstate) ? 0 : 2;
                            int oSt = ours.getBlock(lx, y, lz);
                            int oCls = isCaveAir(oSt) ? 1 : isPlainAir(oSt) ? 0 : 2;
                            mx[tCls][oCls]++;
                            if (ta && oa) {
                                both++; perYBoth[yi]++;
                            } else if (ta) {
                                onlyT++; perYOnlyT[yi]++;
                                int cause = isCaveAir(tstate) ? 0 : isPlainAir(tstate) ? 1 : 2;
                                if (cause == 0) missCaveAir++;
                                else if (cause == 1) missAir++;
                                else missOther++;
                                bandCaveAir[band][cause]++;
                            } else if (oa) {
                                onlyO++; perYOnlyO[yi]++;
                                int ostate = ours.getBlock(lx, y, lz);
                                bandOurs[band][isCaveAir(ostate) ? 0 : isPlainAir(ostate) ? 1 : 2]++;
                            } else neither++;

                            // ★ 可验证层：只看普通 air（排除 cave_air）
                            boolean tAir = isPlainAir(tstate);
                            boolean oAir = isPlainAir(ours.getBlock(lx, y, lz));
                            if (tAir && oAir) perYBothAir[yi]++;
                            else if (tAir) perYOnlyTAir[yi]++;
                            else if (oAir) {
                                perYOnlyOAir[yi]++;
                                int k;
                                if (isCaveAir(tstate)) k = 0;
                                else {
                                    String tnm = BlockStateHelper.getName(tstate);
                                    if (tnm != null && tnm.startsWith("water")) k = 1;
                                    else if (tnm != null && tnm.startsWith("lava")) k = 2;
                                    else if (tnm != null && (tnm.startsWith("stone") || tnm.startsWith("deepslate")
                                             || tnm.startsWith("granite") || tnm.startsWith("diorite")
                                             || tnm.startsWith("andesite") || tnm.startsWith("tuff")
                                             || tnm.startsWith("gravel") || tnm.startsWith("dirt"))) k = 3;
                                    else k = 4;
                                }
                                oursAirTruthIs[band][k]++;
                                if (k == 3) {
                                    perYAirStone[yi]++;
                                    // 分类：真值的 (y+1) 是否也是空气（= 我们多挖的这格
                                    // 恰好是「洞穴底再往下 1 格」= 边界舍入；否则是孤立错位）
                                    int[] s2 = truth.get((y + 1) >> 4);
                                    int t2 = s2 == null ? 0 : s2[(((y + 1) & 15) << 8) | (lz << 4) | lx];
                                    if (isAir(t2)) caveBottomEdge++; else isolatedAir++;
                                    if (sampleN < 24) {
                                        sampleX[sampleN] = cx * 16 + lx;
                                        sampleY[sampleN] = y;
                                        sampleZ[sampleN] = cz * 16 + lz;
                                        sampleN++;
                                    }
                                }
                            }
                        }
                    }
                }

                if (shiftScan) {
                    for (int s = -SHIFT_RANGE; s <= SHIFT_RANGE; s++) {
                        long b2 = 0, o2 = 0;
                        for (int lx = 0; lx < 16; lx++) {
                            for (int lz = 0; lz < 16; lz++) {
                                int ci = lz * 16 + lx;
                                int yStart = Math.max(y0, truthTop[ci] - 1);
                                for (int y = yStart; y < y1; y++) {
                                    int[] sec = truth.get(y >> 4);
                                    if (sec == null) continue;
                                    boolean ta = isAir(sec[((y & 15) << 8) | (lz << 4) | lx]);
                                    int yo = y + s;
                                    boolean oa = yo >= y0 && yo < y1 && isAir(ours.getBlock(lx, yo, lz));
                                    if (ta && oa) b2++;
                                    else if (ta || oa) o2++;
                                }
                            }
                        }
                        int si = s + SHIFT_RANGE;
                        shiftBoth[si] += b2;
                        shiftOnly[si] += o2;
                    }
                }

                // ---- 水平切片: 只看 carver 独自造成的空气(cave_air), 最能暴露形状差异 ----
                if (slice) {
                    for (int sy = 0; sy < 5; sy++) {
                        int y = 4 + sy * 4;
                        if (y >= y1) break;
                        int[] sec = truth.get(y >> 4);
                        if (sec == null) continue;
                        System.out.println("--- y=" + y + " 真值[真值空气] vs 本项目[本项目空气] (16x16) ---");
                        for (int lz = 0; lz < 16; lz++) {
                            StringBuilder a = new StringBuilder();
                            StringBuilder b = new StringBuilder();
                            for (int lx = 0; lx < 16; lx++) {
                                boolean ta = isAir(sec[((y & 15) << 8) | (lz << 4) | lx]);
                                boolean oa = isAir(ours.getBlock(lx, y, lz));
                                a.append(ta ? '.' : '#');
                                b.append(oa ? '.' : '#');
                            }
                            System.out.println(a + "   " + b);
                        }
                    }
                }
            }
        }

        double iou = (double) both / Math.max(1, both + onlyT + onlyO);
        double agree = (double) (both + neither) / Math.max(1, both + neither + onlyT + onlyO);
        System.out.printf("总计: both=%d onlyTruth=%d onlyOurs=%d neither=%d%n",
            both, onlyT, onlyO, neither);
        System.out.printf("★ 洞穴 IoU(交并比) = %.2f%%   逐方块一致率 = %.2f%%%n",
            iou * 100, agree * 100);
        System.out.printf("onlyTruth 成因: 真值cave_air=%d  真值普通air=%d  其他=%d%n",
            missCaveAir, missAir, missOther);
        // ★ 归因分离主指标
        double caveIou = (double) caveBoth / Math.max(1, caveBoth + caveOnlyT + caveOnlyO);
        System.out.printf("★ cave_air IoU(仅雕刻器产物) = %.2f%%   both=%d onlyTruth=%d onlyOurs=%d%n",
            caveIou * 100, caveBoth, caveOnlyT, caveOnlyO);
        double airOnlyIou = (double) (both - caveBoth) / Math.max(1,
            (both - caveBoth) + Math.max(0, onlyT - caveOnlyT) + Math.max(0, onlyO - caveOnlyO));
        System.out.printf("★ 非 cave_air 空气 IoU(噪声/地表) = %.2f%%%n", airOnlyIou * 100);

        // ── ★ 3x3 混淆矩阵与三套口径（终裁 #46 真实达标情况） ──
        System.out.println("★ 3x3 混淆矩阵 [行=真值, 列=我方]  0=普通air 1=cave_air 2=固体");
        System.out.printf("         %12s %12s %12s%n", "我方=普通air", "我方=cave_air", "我方=固体");
        String[] nm = {"真值普通air", "真值cave_air", "真值固体  "};
        for (int i = 0; i < 3; i++) {
            System.out.printf("%-10s %12d %12d %12d%n", nm[i], mx[i][0], mx[i][1], mx[i][2]);
        }
        // 口径 A: 严格普通 air(类型不符即算错) —— 含结构污染
        long aBoth = mx[0][0];
        long aMiss = mx[0][1] + mx[0][2];
        long aExtra = mx[1][0] + mx[2][0];
        System.out.printf("口径A 严格普通air: both=%d 缺=%d(其中写成cave_air=%d) 多=%d(其中真值cave_air=%d) IoU=%.2f%%%n",
            aBoth, aMiss, mx[0][1], aExtra, mx[1][0],
            100.0 * aBoth / Math.max(1, aBoth + aMiss + aExtra));
        // 口径 B: 纯噪声洞穴(两侧任一是 cave_air 的格全部剔除) —— 排除结构污染
        long bBoth = mx[0][0];
        long bMiss = mx[0][2];
        long bExtra = mx[2][0];
        System.out.printf("口径B 纯噪声洞穴(剔除cave_air格): both=%d 缺(我方固体)=%d 多(我方空气)=%d IoU=%.2f%%%n",
            bBoth, bMiss, bExtra, 100.0 * bBoth / Math.max(1, bBoth + bMiss + bExtra));
        // 口径 C: 结构层 cave_air
        long cBoth = mx[1][1];
        System.out.printf("口径C 结构层 cave_air: both=%d 仅真值=%d 仅我方=%d IoU=%.2f%%%n",
            cBoth, mx[1][0] + mx[1][2], mx[0][1] + mx[2][1],
            100.0 * cBoth / Math.max(1, cBoth + mx[1][0] + mx[1][2] + mx[0][1] + mx[2][1]));
        System.out.println("  说明: 口径A 混入结构错位(真值cave_air被我方写成普通air 等);");
        System.out.println("        口径B 才是 #46 该看的「噪声洞穴本体」指标; 口径C 由矿井位置决定(基准问题)。");
        System.out.println("★ y段交叉表 (缺量按真值方块类型分; 多量按我方写入类型分)");
        System.out.printf("%-12s %10s %10s %10s %10s%n", "y段", "缺cave_air", "缺air", "多cave_air", "多air");
        for (int i = 0; i < NBAND; i++) {
            if (bandCaveAir[i][0] + bandCaveAir[i][1] + bandOurs[i][0] + bandOurs[i][1] == 0) continue;
            System.out.printf("%-12s %10d %10d %10d %10d%n",
                bandLo[i] + ".." + (bandLo[i + 1] - 1),
                bandCaveAir[i][0], bandCaveAir[i][1], bandOurs[i][0], bandOurs[i][1]);
        }
        System.out.println("★ 我方多挖 air 的位置上，真值是什么？(0cave_air 1water 2lava 3stone 4other)");
        for (int i = 0; i < NBAND; i++) {
            long tot = 0;
            for (int k = 0; k < 5; k++) tot += oursAirTruthIs[i][k];
            if (tot == 0) continue;
            System.out.printf("%-12s cave_air=%-6d water=%-6d lava=%-6d stone=%-6d other=%-6d%n",
                bandLo[i] + ".." + (bandLo[i + 1] - 1),
                oursAirTruthIs[i][0], oursAirTruthIs[i][1], oursAirTruthIs[i][2],
                oursAirTruthIs[i][3], oursAirTruthIs[i][4]);
        }
        System.out.println("★ 区块过滤: full=" + fullChunks + " 非full(跳过)=" + skippedNotFull
            + " 缺失=" + skippedMissing);
        System.out.println("★ 过度雕刻(我方=air & 真值=石头/深板岩) 逐Y 分布");
        {
            long tot = 0;
            for (int y = y0; y < y1; y++) tot += perYAirStone[y - DimensionType.OVERWORLD.minY];
            System.out.println("  合计 = " + tot + "  （真值上方也是空气的边界格 = " + caveBottomEdge
                + "，孤立错位 = " + isolatedAir + "）");
            for (int y = y0; y < y1; y++) {
                long v = perYAirStone[y - DimensionType.OVERWORLD.minY];
                if (v == 0) continue;
                System.out.printf("%4d %6d%n", y, v);
            }
            StringBuilder sb = new StringBuilder("  样本: ");
            for (int i = 0; i < sampleN; i++) {
                sb.append("(").append(sampleX[i]).append(",").append(sampleY[i])
                  .append(",").append(sampleZ[i]).append(") ");
            }
            System.out.println(sb);
        }
        System.out.printf("地形校验: 列顶一致=%d 不一致=%d (%.2f%%)  平均|Δ|=%s  最大|Δ|=%d%n",
            topSame, topDiff, 100.0 * topSame / Math.max(1, topSame + topDiff),
            topDiff == 0 ? "0" : String.format("%.2f", (double) topAbsSum / topDiff), topMaxDiff);
        System.out.println("★ 逐Y cave_air 产出 (真值/我方/比值) —— 直接测量雕刻器输出");
        for (int y = y0; y < y1; y += 4) {
            int yi = y - DimensionType.OVERWORLD.minY;
            long v = profTruthCaveAir[yi], o = profOursCaveAir[yi];
            if (v == 0 && o == 0) continue;
            System.out.printf("%4d %8d %8d   %s%n", y, v, o,
                v == 0 ? "n/a" : String.format("%.0f%%", 100.0 * o / v));
        }
        System.out.println("y      both   onlyT   onlyO     IoU");
        for (int y = y0; y < y1; y += 4) {
            int yi = y - DimensionType.OVERWORLD.minY;
            long b = perYBoth[yi], t = perYOnlyT[yi], o = perYOnlyO[yi];
            double r = (double) b / Math.max(1, b + t + o);
            System.out.printf("%4d %7d %7d %7d   %5.1f%%%n", y, b, t, o, r * 100);
        }
        System.out.println("★ 逐Y 普通air(排除cave_air, = 可验证层) both/onlyT/onlyO/IoU");
        {
            // ★ 合计必须遍历**全部** y（早前版本在打印循环里 y += 4，合计只覆盖 1/4 的 Y，
            //   得出的 87.9% 是有偏的）。
            long ab = 0, at = 0, ao = 0;
            for (int y = y0; y < y1; y++) {
                int yi = y - DimensionType.OVERWORLD.minY;
                ab += perYBothAir[yi]; at += perYOnlyTAir[yi]; ao += perYOnlyOAir[yi];
            }
            System.out.printf("合计(全部Y) %7d %7d %7d   %5.1f%%%n", ab, at, ao,
                100.0 * ab / Math.max(1, ab + at + ao));
            for (int y = y0; y < y1; y += 4) {
                int yi = y - DimensionType.OVERWORLD.minY;
                long b = perYBothAir[yi], t = perYOnlyTAir[yi], o = perYOnlyOAir[yi];
                if (b + t + o == 0) continue;
                System.out.printf("%4d %7d %7d %7d   %5.1f%%%n", y, b, t, o, 100.0 * b / Math.max(1, b + t + o));
            }
        }
        if (shiftScan) {
            int best = SHIFT_RANGE;
            double bestR = -1;
            for (int s = -SHIFT_RANGE; s <= SHIFT_RANGE; s++) {
                int si = s + SHIFT_RANGE;
                double r = (double) shiftBoth[si] / Math.max(1, shiftBoth[si] + shiftOnly[si]);
                if (r > bestR) { bestR = r; best = s; }
            }
            System.out.println("★ 垂直位移扫描 (真值 = 本项目 + shift); 最优 shift=" + best);
        }
        System.out.flush();
        // WorldManager 的 IO 线程池是非守护线程, 不显式退出会被 timeout 杀掉且丢失缓冲输出
        System.exit(0);
    }

    private static int bandOf(int y, int[] bandLo) {
        for (int i = 0; i < bandLo.length - 1; i++) {
            if (y < bandLo[i + 1]) return i;
        }
        return bandLo.length - 2;
    }

    private static boolean isAir(int st) {
        if (st == 0) return true;
        String n = BlockStateHelper.getName(st);
        return n != null && n.contains("air");
    }

    private static boolean isCaveAir(int st) {
        if (st == 0) return false;
        return "cave_air".equals(strip(BlockStateHelper.getName(st)));
    }

    private static boolean isPlainAir(int st) {
        if (st == 0) return true;
        return "air".equals(strip(BlockStateHelper.getName(st)));
    }

    private static String strip(String s) {
        if (s == null) return "";
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ProbeCaves() {}
}