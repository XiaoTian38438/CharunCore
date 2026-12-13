import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.FileDescriptor;
import java.io.PrintStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * CharunCore 启动器：从 GitHub 拉取最新运行包、校验 SHA-256、解压、启动服务端。
 *
 * <p><b>本启动器自身只要求 Java 8+</b>（用 {@code --release 8} 编译），
 * 这样在"默认 java 是 1.8"的机器上也能跑起来、给出可读提示，
 * 并自动寻找本机 JDK 21 来启动服务端（服务端需要 21）。
 *
 * <p>命令行：
 * <pre>
 *   java -jar CharunLauncher.jar                  # 正常启动（有更新就更新）
 *   java -jar CharunLauncher.jar --force           # 强制重新下载
 *   java -jar CharunLauncher.jar --no-update       # 跳过更新，直接启动
 *   java -jar CharunLauncher.jar --check           # 只检查/安装，不启动
 *   java -jar CharunLauncher.jar --dist-file x.zip # 用本地 zip（离线/自测）
 *   java -jar CharunLauncher.jar --manifest URL    # 指定 manifest
 *   java -jar CharunLauncher.jar --dir DIR         # 指定安装根目录
 *   java -jar CharunLauncher.jar --java PATH       # 指定用哪个 java 启动服务端
 *   java -jar CharunLauncher.jar -- <服务端参数...>
 * </pre>
 */
public final class CharunLauncher {

    private static final String DEFAULT_MANIFEST =
            "https://raw.githubusercontent.com/XiaoTian38438/CharunCore/main/1.21.11/launcher.json";
    private static final String[] FALLBACK_MANIFESTS = {
            "https://cdn.jsdelivr.net/gh/XiaoTian38438/CharunCore@main/1.21.11/launcher.json",
            "https://api.github.com/repos/XiaoTian38438/CharunCore/contents/launcher.json?ref=main/1.21.11"
    };

    private static final long MIB = 1024L * 1024L;
    private static final String UA = "CharunLauncher/1.2";
    /** 启动器自身应当使用的控制台输出编码（UTF-8 / GBK…）。 */
    private static String consoleEncoding = "UTF-8";
    private static String consoleDiag = "not initialized";

    public static void main(String[] args) {
        ensureUtf8Console();
        Options opt = Options.parse(args);
        if (opt.showVersion) {
            System.out.println("CharunLauncher 1.2 (protocol 774 / MC 1.21.11)");
            System.out.println("running JVM: " + System.getProperty("java.version")
                    + " (" + System.getProperty("java.home") + ")");
            System.out.println("console     : " + consoleDiag);
            System.out.println("encoding    : " + consoleEncoding
                    + "  (all launcher text below/above is ASCII on purpose)");
            System.out.println("hint        : if server log shows garbled CJK, run with CHARUN_CONSOLE=gbk");
            return;
        }
        try {
            Path root = opt.dir != null ? opt.dir.toAbsolutePath() : jarDir().toAbsolutePath();
            Path run = root.resolve("run");
            Files.createDirectories(run);

            Manifest mf = null;
            try {
                mf = loadManifest(opt);
            } catch (Exception e) {
                if (!opt.noUpdate) System.out.println("[启动器] ! 读取清单失败: " + e.getMessage());
            }
            if (mf == null && opt.distFile != null) mf = Manifest.fromLocal(opt.distFile);

            if (!opt.noUpdate && mf != null) {
                update(run, mf, opt);
            } else if (!Files.exists(run.resolve("charuncore-core.jar"))) {
                die("本地没有运行包，且已禁用更新。请去掉 --no-update 后重试。");
            }

            if (opt.checkOnly) {
                System.out.println("[启动器] 检查完成（--check 模式，不启动服务端）。");
                return;
            }
            launch(run, mf, opt);
        } catch (Exception e) {
            System.out.println("[启动器] 失败: " + e);
            e.printStackTrace();
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ 清单

    private static Manifest loadManifest(Options opt) throws Exception {
        if (opt.manifest != null) {
            String body = opt.manifest.startsWith("http")
                    ? httpGet(opt.manifest) : readText(Paths.get(opt.manifest));
            return Manifest.parse(opt.manifest.contains("api.github.com")
                    ? Manifest.extractApiContent(body) : body);
        }
        Exception last = null;
        String[] urls = new String[1 + FALLBACK_MANIFESTS.length];
        urls[0] = DEFAULT_MANIFEST;
        System.arraycopy(FALLBACK_MANIFESTS, 0, urls, 1, FALLBACK_MANIFESTS.length);
        for (String u : urls) {
            try {
                if (u.contains("api.github.com")) {
                    return Manifest.parse(Manifest.extractApiContent(httpGet(u)));
                }
                return Manifest.parse(httpGet(u));
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("无可用清单地址");
    }

    // ------------------------------------------------------------------ 更新

    private static void update(Path run, Manifest mf, Options opt) throws Exception {
        Path stateFile = run.resolve(".launcher-state.json");
        String installedVer = null, installedSha = null;
        if (Files.exists(stateFile)) {
            String st = readText(stateFile);
            installedVer = Manifest.field(st, "version");
            installedSha = Manifest.field(st, "sha256");
        }
        boolean upToDate = !opt.force
                && mf.sha256 != null && mf.sha256.equalsIgnoreCase(nz(installedSha))
                && Files.exists(run.resolve("charuncore-core.jar"));
        if (upToDate) {
            System.out.println("[启动器] 已是最新版本 " + installedVer + "，跳过下载。");
            return;
        }

        System.out.println("[启动器] 安装/更新到 " + mf.version + " ...");
        Path tmpZip = run.resolve(".download.tmp");
        byte[] digest;
        long size;

        if (opt.distFile != null) {
            Files.copy(opt.distFile, tmpZip, StandardCopyOption.REPLACE_EXISTING);
            digest = sha256(tmpZip);
            size = Files.size(tmpZip);
        } else {
            List<String> urls = mf.distUrls();
            Exception last = null;
            digest = null;
            size = -1;
            for (int attempt = 1; attempt <= 2; attempt++) {
                for (String u : urls) {
                    try {
                        System.out.println("[启动器] 下载: " + u);
                        download(u, tmpZip, mf.size);
                        digest = sha256(tmpZip);
                        size = Files.size(tmpZip);
                        if (mf.size > 0 && size != mf.size) {
                            throw new IOException("大小不符: 期望 " + mf.size + " 实得 " + size);
                        }
                        if (mf.sha256 != null && !hex(digest).equalsIgnoreCase(mf.sha256)) {
                            throw new IOException("SHA-256 不符: 期望 " + mf.sha256
                                    + " 实得 " + hex(digest));
                        }
                        last = null;
                        break;
                    } catch (Exception e) {
                        last = e;
                        System.out.println("[启动器] ! 该地址失败: " + e.getMessage());
                    }
                }
                if (last == null) break;
                System.out.println("[启动器] 第 " + attempt + " 轮下载失败，重试...");
            }
            if (last != null || digest == null) {
                throw last != null ? last : new IOException("下载失败");
            }
        }

        System.out.println("[启动器] 校验通过（" + (size / MIB) + " MB, sha256 "
                + hex(digest).substring(0, 16) + "...）");

        Path stage = run.resolve(".staging");
        deleteRecursively(stage);
        Files.createDirectories(stage);
        int entries = unzip(tmpZip, stage);
        if (!Files.exists(stage.resolve("charuncore-core.jar"))) {
            throw new IOException("运行包缺少 charuncore-core.jar（解压 " + entries + " 项）");
        }

        for (String managed : new String[]{"json", "block", "data", "lib"}) {
            deleteRecursively(run.resolve(managed));
        }
        Files.deleteIfExists(run.resolve("charuncore-core.jar"));
        DirectoryStream<Path> ds = Files.newDirectoryStream(stage);
        try {
            for (Path p : ds) {
                Files.move(p, run.resolve(p.getFileName().toString()),
                        StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            ds.close();
        }
        deleteRecursively(stage);
        Files.deleteIfExists(tmpZip);

        String state = "{\n  \"version\": \"" + mf.version + "\",\n  \"sha256\": \""
                + hex(digest) + "\",\n  \"installedAt\": \"" + java.time.Instant.now() + "\"\n}\n";
        Files.write(stateFile, state.getBytes(StandardCharsets.UTF_8));
        System.out.println("[启动器] 安装完成。");
    }

    // ------------------------------------------------------------------ 启动

    private static void launch(Path run, Manifest mf, Options opt) throws Exception {
        int cur = javaMajor();
        String java = opt.javaPath;
        if (java == null) {
            if (cur >= 21) {
                java = javaExecutable();
            } else {
                System.out.println("[启动器] 当前 Java 是 " + System.getProperty("java.version")
                        + "，服务端需要 JDK 21+，正在自动查找本机 JDK 21 ...");
                java = findJava21();
            }
        }
        if (java == null) {
            System.out.println("[启动器] 找不到 JDK 21+。");
            System.out.println("         请安装 JDK 21，或设置 JAVA_HOME 指向它，");
            System.out.println("         或用 --java \"C:\\Program Files\\Java\\jdk-21\\bin\\java.exe\" 指定。");
            System.exit(1);
        }

        List<String> cmd = new ArrayList<String>();
        cmd.add(java);
        List<String> jvm = mf != null ? mf.jvmArgs : defaultJvm();
        cmd.addAll(jvm);
        // 只固定文件编码；**不要**强行指定 stdout 编码 ——
        // Java 18+ 默认用控制台代码页编码输出，Windows 默认 cmd 是 GBK(936)，
        // 硬写 UTF-8 会让中文在默认窗口里变成"閰嶇疆"这种乱码。
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(run.resolve("charuncore-core.jar") + File.pathSeparator
                + run.resolve("lib") + File.separator + "*");
        cmd.add(mf != null ? mf.mainClass : "com.CharunCore.server.Main");
        for (String a : opt.serverArgs) cmd.add(a);

        System.out.println("[启动器] 使用 " + java);
        System.out.println("[启动器] 启动服务端...（工作目录 " + run + "）");
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(run.toFile());
        // stdin 留给服务端（控制台命令照旧可用）；stdout/stderr 由启动器转码后再输出。
        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        Thread pump = new Thread(new Runnable() {
            @Override public void run() { pump(proc.getInputStream()); }
        }, "log-pump");
        pump.setDaemon(true);
        pump.start();
        int code = proc.waitFor();
        pump.join(2000);
        System.out.println("[启动器] 服务端退出，code=" + code);
        System.exit(code);
    }

    private static List<String> defaultJvm() {
        List<String> l = new ArrayList<String>();
        l.add("-Xms1G");
        l.add("-Xmx4G");
        return l;
    }

    private static String javaExecutable() {
        Path p = Paths.get(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java");
        return Files.exists(p) ? p.toString() : "java";
    }

    /** 当前 JVM 主版本号（8 / 11 / 17 / 21 ...）。 */
    private static int javaMajor() {
        String v = System.getProperty("java.specification.version", "1.8");
        if (v.startsWith("1.")) v = v.substring(2);
        int i = v.indexOf('.');
        if (i > 0) v = v.substring(0, i);
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 找本机 JDK 21+：先 JAVA_HOME，再扫常见安装目录（Windows Program Files / Unix /usr/lib/jvm）。
     * 每个候选都实际跑一次 {@code -version} 校验，避免拿到 JRE 或坏路径。
     */
    private static String findJava21() {
        List<String> cands = new ArrayList<String>();
        addJavaBin(cands, System.getenv("JAVA_HOME"));
        String programFiles = System.getenv("ProgramFiles");
        String programFilesX86 = System.getenv("ProgramFiles(x86)");
        String localAppData = System.getenv("LOCALAPPDATA");
        if (isWindows()) {
            scanVendorDirs(cands, programFiles == null ? null : programFiles + "\\Java");
            scanVendorDirs(cands, programFiles == null ? null : programFiles + "\\Eclipse Adoptium");
            scanVendorDirs(cands, programFiles == null ? null : programFiles + "\\Microsoft");
            scanVendorDirs(cands, programFiles == null ? null : programFiles + "\\Zulu");
            scanVendorDirs(cands, programFilesX86 == null ? null : programFilesX86 + "\\Java");
            scanVendorDirs(cands, localAppData == null ? null : localAppData + "\\Programs\\Eclipse Adoptium");
        } else {
            scanVendorDirs(cands, "/usr/lib/jvm");
            scanVendorDirs(cands, "/Library/Java/JavaVirtualMachines");
        }
        for (String c : cands) {
            if (majorOf(c) >= 21) return c;
        }
        return null;
    }

    private static void addJavaBin(List<String> out, String home) {
        if (home == null || home.trim().isEmpty()) return;
        Path p = Paths.get(home, "bin", isWindows() ? "java.exe" : "java");
        if (Files.exists(p)) out.add(p.toString());
    }

    private static void scanVendorDirs(List<String> out, String base) {
        if (base == null) return;
        File dir = new File(base);
        if (!dir.isDirectory()) return;
        File[] subs = dir.listFiles();
        if (subs == null) return;
        for (File f : subs) addJavaBin(out, f.getAbsolutePath());
    }

    /** 跑 {@code <java> -version} 并解析主版本；失败返回 0。 */
    private static int majorOf(String javaPath) {
        try {
            ProcessBuilder pb = new ProcessBuilder(javaPath, "-version");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            p.waitFor();
            int q1 = out.indexOf('"');
            int q2 = q1 >= 0 ? out.indexOf('"', q1 + 1) : -1;
            if (q1 < 0 || q2 < 0) return 0;
            String v = out.substring(q1 + 1, q2);
            if (v.startsWith("1.")) v = v.substring(2);
            int i = v.indexOf('.');
            if (i > 0) v = v.substring(0, i);
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------ 网络

    private static Proxy proxyFor(URL url) {
        String p = firstNonEmpty(System.getenv("HTTPS_PROXY"), System.getenv("https_proxy"),
                System.getenv("HTTP_PROXY"), System.getenv("http_proxy"),
                System.getenv("ALL_PROXY"), System.getenv("all_proxy"));
        if (p == null) {
            String host = System.getProperty("https.proxyHost");
            String port = System.getProperty("https.proxyPort", "80");
            if (host != null) p = "http://" + host + ":" + port;
        }
        if (p == null || p.trim().isEmpty()) return null;
        try {
            String v = p.contains("://") ? p : "http://" + p;
            URL u = new URL(v);
            String noProxy = nz(System.getenv("NO_PROXY")).toLowerCase(Locale.ROOT);
            String h = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
            if (h.equals("localhost") || h.equals("127.0.0.1") || h.equals("::1")
                    || (!noProxy.isEmpty() && noProxy.contains(h))) {
                return Proxy.NO_PROXY;
            }
            int port = u.getPort() > 0 ? u.getPort() : 80;
            return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(u.getHost(), port));
        } catch (Exception e) {
            return null;
        }
    }

    private static HttpURLConnection open(String url, int connectMs, int readMs) throws IOException {
        URL u = new URL(url);
        Proxy proxy = proxyFor(u);
        HttpURLConnection c = (HttpURLConnection) (proxy == null
                ? u.openConnection() : u.openConnection(proxy));
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json, text/plain, */*");
        return c;
    }

    private static String httpGet(String url) throws IOException {
        String cur = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = open(cur, 15000, 30000);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("HTTP " + code + " 无 Location");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            if (code / 100 != 2) throw new IOException("HTTP " + code + " @ " + cur);
            InputStream in = c.getInputStream();
            try {
                return readAll(in);
            } finally {
                in.close();
                c.disconnect();
            }
        }
        throw new IOException("重定向次数过多: " + url);
    }

    private static void download(String url, Path out, long expectSize) throws IOException {
        String cur = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = open(cur, 20000, 60000);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("HTTP " + code + " 无 Location");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            if (code / 100 != 2) throw new IOException("HTTP " + code);
            long total = c.getContentLengthLong();
            if (total <= 0) total = expectSize;
            InputStream in = new BufferedInputStream(c.getInputStream());
            OutputStream os = new BufferedOutputStream(new FileOutputStream(out.toFile()));
            try {
                byte[] buf = new byte[65536];
                long done = 0;
                int lastPct = -1;
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    done += n;
                    if (total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct != lastPct && pct % 5 == 0) {
                            System.out.print("\r[启动器]   " + pct + "%  " + (done / MIB)
                                    + "/" + (total / MIB) + " MB");
                            lastPct = pct;
                        }
                    }
                }
                System.out.println();
            } finally {
                try { os.close(); } catch (Exception ignored) { }
                try { in.close(); } catch (Exception ignored) { }
                c.disconnect();
            }
            return;
        }
        throw new IOException("重定向次数过多: " + url);
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ 文件

    /**
     * Windows 控制台默认代码页是 936(GBK)，而服务端日志（Mojang log4j 控制台 appender）
     * 输出的是 **UTF-8** 字节 ⇒ 中文会变成"閰嶇疆"这种乱码。
     *
     * <p>所以在启动任何东西之前，先把当前控制台切到 65001(UTF-8)，并把启动器自己的
     * System.out/err 也换成 UTF-8 —— 否则 Java 8 的启动器会按 GBK 输出，和 65001 控制台又不一致。
     *
     * <p>只在**有真实控制台**时做（重定向到文件/管道的场景不做，避免影响批处理与日志）。
     */
    private static boolean ensureUtf8Console() {
        if (!isWindows()) {
            consoleEncoding = "UTF-8";
            consoleDiag = "non-Windows, assume UTF-8";
            return true;
        }
        if (!nz(System.getenv("CHARUN_NO_CHCP")).isEmpty()) {
            consoleEncoding = nativeEncoding();
            consoleDiag = "CHARUN_NO_CHCP=1, keep " + consoleEncoding;
            return "UTF-8".equalsIgnoreCase(consoleEncoding);
        }
        String forced = nz(System.getenv("CHARUN_CONSOLE")).toLowerCase(Locale.ROOT);
        if ("utf8".equals(forced) || "utf-8".equals(forced)) {
            consoleEncoding = "UTF-8";
            consoleDiag = "CHARUN_CONSOLE=utf8 (forced)";
            setStdUtf8();
            return true;
        }
        if ("gbk".equals(forced)) {
            consoleEncoding = nativeEncoding();
            consoleDiag = "CHARUN_CONSOLE=gbk (forced " + consoleEncoding + ")";
            setStdNative();
            return false;
        }

        // ① 真正切换：必须 **inheritIO** 共享父控制台，否则 chcp 可能作用在子进程新建的
        //    console 上 —— 读回来是 65001，父控制台其实还是 936（这正是上一次假阳性的来源）。
        try {
            new ProcessBuilder("cmd", "/c", "chcp 65001 >nul").inheritIO().start().waitFor();
        } catch (Exception ignored) { }

        // ② 读回当前控制台代码页验证（同一个 console，读到什么就是父进程真实状态）
        String raw = runChcp();
        if (raw != null && raw.contains("65001")) {
            consoleEncoding = "UTF-8";
            consoleDiag = "chcp 65001 ok (" + oneLine(raw) + ")";
            setStdUtf8();
            return true;
        }
        // 切不过去：按系统 ANSI（GBK）输出，并把 System.out 也显式设成同一编码 ——
        // JDK 18+ 的 file.encoding 恒为 UTF-8，不显式设置会和 GBK 控制台错位。
        consoleEncoding = nativeEncoding();
        consoleDiag = (raw == null ? "chcp failed" : "chcp still " + oneLine(raw))
                + ", output as " + consoleEncoding + " (console="
                + (System.console() != null ? "yes" : "no") + ")";
        setStdNative();
        return "UTF-8".equalsIgnoreCase(consoleEncoding);
    }

    private static void setStdUtf8() {
        try {
            System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8"));
            System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, "UTF-8"));
        } catch (Exception ignored) { }
    }

    private static void setStdNative() {
        try {
            System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, consoleEncoding));
            System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, consoleEncoding));
        } catch (Exception ignored) { }
    }

    /** 执行 chcp 65001 并返回其输出（失败返回 null）。 */
    private static String runChcp() {
        try {
            Process p = new ProcessBuilder("cmd", "/c", "chcp 65001")
                    .redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), nativeEncoding()));
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            p.waitFor();
            return sb.toString().trim();
        } catch (Exception e) {
            return null;
        }
    }

    private static String oneLine(String s) {
        String t = s.replace('\r', ' ').replace('\n', ' ').trim();
        return t.length() > 60 ? t.substring(0, 60) + "…" : t;
    }

    private static String nativeEncoding() {
        String n = System.getProperty("native.encoding");
        if (n == null || n.isEmpty()) n = System.getProperty("sun.jnu.encoding");
        if (n == null || n.isEmpty()) n = "GBK";
        return n;
    }

    /**
     * 把子进程输出按 **UTF-8** 解码，再用启动器的输出编码写到控制台。
     *
     * <p>这是不依赖 chcp 的兜底：无论控制台是 65001 还是 936，中文都能正确显示 ——
     * 转码发生在启动器内部，不再指望控制台自己认对编码。
     */
    private static void pump(InputStream in) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1 << 16);
            String line;
            while ((line = r.readLine()) != null) {
                System.out.println(line);
            }
        } catch (Exception ignored) {
            // 服务端退出时流关闭会走到这里，正常
        } finally {
            System.out.flush();
        }
    }

    private static Path jarDir() throws Exception {
        URI uri = CharunLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        Path p = Paths.get(uri);
        return Files.isDirectory(p) ? p : p.getParent();
    }

    private static int unzip(Path zip, Path dest) throws IOException {
        int count = 0;
        ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zip)));
        try {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName().replace('\\', '/');
                if (name.startsWith("/") || name.contains("..")) {
                    throw new IOException("运行包含非法路径: " + name);
                }
                if (name.equals("META-INF/") || name.startsWith("META-INF/")) continue;
                Path target = dest.resolve(name).normalize();
                if (!target.startsWith(dest)) throw new IOException("越界路径: " + name);
                if (e.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zis, target, StandardCopyOption.REPLACE_EXISTING);
                }
                count++;
            }
        } finally {
            zis.close();
        }
        return count;
    }

    private static byte[] sha256(Path p) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = Files.newInputStream(p);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        return md.digest();
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static void deleteRecursively(Path p) throws IOException {
        if (!Files.exists(p)) return;
        if (Files.isDirectory(p)) {
            DirectoryStream<Path> ds = Files.newDirectoryStream(p);
            try {
                for (Path c : ds) deleteRecursively(c);
            } finally {
                ds.close();
            }
        }
        Files.deleteIfExists(p);
    }

    private static String readText(Path p) throws IOException {
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && !v.trim().isEmpty()) return v;
        return null;
    }

    private static void die(String msg) {
        System.out.println("[启动器] " + msg);
        System.exit(1);
    }

    // ------------------------------------------------------------------ 类型

    private static final class Manifest {
        String version = "unknown";
        String mainClass = "com.CharunCore.server.Main";
        String sha256;
        long size;
        List<String> jvmArgs = defaultJvm();
        List<String> urls = new ArrayList<String>();

        List<String> distUrls() { return urls; }

        static Manifest fromLocal(Path zip) throws Exception {
            Manifest m = new Manifest();
            m.version = "local-" + Files.getLastModifiedTime(zip).toMillis();
            m.sha256 = null;
            m.size = Files.size(zip);
            m.urls.add(zip.toUri().toString());
            return m;
        }

        static Manifest parse(String json) throws IOException {
            Manifest m = new Manifest();
            String v = field(json, "version");
            if (v != null) m.version = v;
            String mc = field(json, "mainClass");
            if (mc != null) m.mainClass = mc;
            String d = object(json, "dist");
            if (d == null) throw new IOException("清单缺少 dist 字段");
            String sha = field(d, "sha256");
            if (sha != null) m.sha256 = sha;
            String sz = field(d, "size");
            if (sz != null) {
                try { m.size = Long.parseLong(sz.trim()); } catch (Exception ignored) { }
            }
            String one = field(d, "url");
            if (one != null) m.urls.add(one);
            String arr = array(d, "urls");
            if (arr != null) {
                for (String u : arr.split("\"")) {
                    if (u.startsWith("http")) m.urls.add(u);
                }
            }
            String jvm = array(json, "jvmArgs");
            if (jvm != null) {
                List<String> a = new ArrayList<String>();
                for (String s : jvm.split("\"")) {
                    String t = s.trim();
                    if (t.startsWith("-")) a.add(t);
                }
                if (!a.isEmpty()) m.jvmArgs = a;
            }
            if (m.urls.isEmpty()) throw new IOException("清单里没有可用的 dist.url");
            return m;
        }

        /** GitHub contents API 的 JSON 里 content 是 base64 的 manifest。 */
        static String extractApiContent(String apiJson) throws IOException {
            String enc = field(apiJson, "encoding");
            String content = field(apiJson, "content");
            if (content == null) throw new IOException("GitHub API 返回没有 content");
            if (enc != null && enc.contains("base64")) {
                String cleaned = content.replace("\\n", "").replace("\n", "").replace(" ", "");
                return new String(Base64.getDecoder().decode(cleaned), StandardCharsets.UTF_8);
            }
            return content;
        }

        /** 极简 JSON 取值（够用即可，不引第三方库）。 */
        static String field(String json, String key) {
            String needle = "\"" + key + "\"";
            int i = json.indexOf(needle);
            if (i < 0) return null;
            int c = json.indexOf(':', i + needle.length());
            if (c < 0) return null;
            int p = c + 1;
            while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
            if (p >= json.length()) return null;
            if (json.charAt(p) == '"') {
                StringBuilder sb = new StringBuilder();
                for (int k = p + 1; k < json.length(); k++) {
                    char ch = json.charAt(k);
                    if (ch == '\\' && k + 1 < json.length()) {
                        char n = json.charAt(k + 1);
                        if (n == 'n' || n == 't' || n == 'r') { k++; continue; }
                        sb.append(n);
                        k++;
                    } else if (ch == '"') {
                        return sb.toString();
                    } else {
                        sb.append(ch);
                    }
                }
                return sb.toString();
            }
            int e = p;
            while (e < json.length() && ",}] \n\r\t".indexOf(json.charAt(e)) < 0) e++;
            return json.substring(p, e);
        }

        static String object(String json, String key) {
            String needle = "\"" + key + "\"";
            int i = json.indexOf(needle);
            if (i < 0) return null;
            int b = json.indexOf('{', i);
            if (b < 0) return null;
            int depth = 0;
            for (int k = b; k < json.length(); k++) {
                char ch = json.charAt(k);
                if (ch == '{') depth++;
                else if (ch == '}') { depth--; if (depth == 0) return json.substring(b, k + 1); }
            }
            return null;
        }

        static String array(String json, String key) {
            String needle = "\"" + key + "\"";
            int i = json.indexOf(needle);
            if (i < 0) return null;
            int b = json.indexOf('[', i);
            if (b < 0) return null;
            int depth = 0;
            for (int k = b; k < json.length(); k++) {
                char ch = json.charAt(k);
                if (ch == '[') depth++;
                else if (ch == ']') { depth--; if (depth == 0) return json.substring(b, k + 1); }
            }
            return null;
        }
    }

    private static final class Options {
        Path dir;
        Path distFile;
        String manifest;
        String javaPath;
        boolean noUpdate;
        boolean force;
        boolean checkOnly;
        boolean showVersion;
        String[] serverArgs = new String[0];

        static Options parse(String[] a) {
            Options o = new Options();
            List<String> rest = new ArrayList<String>();
            for (int i = 0; i < a.length; i++) {
                String s = a[i];
                if (s.equals("--dir") && i + 1 < a.length) o.dir = Paths.get(a[++i]);
                else if (s.equals("--dist-file") && i + 1 < a.length) o.distFile = Paths.get(a[++i]);
                else if (s.equals("--manifest") && i + 1 < a.length) o.manifest = a[++i];
                else if (s.equals("--java") && i + 1 < a.length) o.javaPath = a[++i];
                else if (s.equals("--no-update")) o.noUpdate = true;
                else if (s.equals("--force")) o.force = true;
                else if (s.equals("--check")) o.checkOnly = true;
                else if (s.equals("--version")) o.showVersion = true;
                else if (s.equals("--")) {
                    for (int k = i + 1; k < a.length; k++) rest.add(a[k]);
                    break;
                } else rest.add(s);
            }
            o.serverArgs = rest.toArray(new String[0]);
            return o;
        }
    }

    private CharunLauncher() {}
}
