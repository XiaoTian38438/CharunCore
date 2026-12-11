import java.io.*;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * CharunCore 启动器：从 GitHub 拉取最新运行包、校验 SHA-256、解压、启动服务端。
 *
 * <p>流程等价于官方启动 jar：
 * <ol>
 *   <li>读远端 {@code launcher.json}（版本 + 运行包 URL + SHA-256 + 大小）；</li>
 *   <li>与本地 {@code .launcher-state.json} 比对，不同则下载；</li>
 *   <li>校验大小与 SHA-256（不一致即丢弃重下，最多 2 次）；</li>
 *   <li>解压到 {@code run/}，只覆盖受管目录（json/block/data/lib/核心 jar），
 *       保留 world/ logs/ plugins/ 与所有配置；</li>
 *   <li>用当前 JVM 的 java 启动 {@code com.CharunCore.server.Main}。</li>
 * </ol>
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
 *   java -jar CharunLauncher.jar -- <服务端参数...>
 * </pre>
 */
public final class CharunLauncher {

    private static final String DEFAULT_MANIFEST =
            "https://raw.githubusercontent.com/XiaoTian38438/CharunCore/main/1.21.11/launcher.json";
    /** 备用 manifest 通道（raw 被墙时走 jsDelivr / GitHub API）。 */
    private static final String[] FALLBACK_MANIFESTS = {
            "https://cdn.jsdelivr.net/gh/XiaoTian38438/CharunCore@main/1.21.11/launcher.json",
            "https://api.github.com/repos/XiaoTian38438/CharunCore/contents/launcher.json?ref=main/1.21.11"
    };

    private static final long MIB = 1024L * 1024L;

    public static void main(String[] args) {
        Options opt = Options.parse(args);
        if (opt.showVersion) {
            System.out.println("CharunLauncher 1.0 (protocol 774 / MC 1.21.11)");
            return;
        }
        try {
            Path root = opt.dir != null ? opt.dir.toAbsolutePath()
                    : jarDir().toAbsolutePath();
            Path run = root.resolve("run");
            Files.createDirectories(run);

            Manifest mf = null;
            try {
                mf = loadManifest(opt);
            } catch (Exception e) {
                if (!opt.noUpdate) {
                    System.out.println("[启动器] ! 读取清单失败: " + e.getMessage());
                }
            }

            // 离线/自测：直接给了本地运行包，清单读不到也能装
            if (mf == null && opt.distFile != null) {
                mf = Manifest.fromLocal(opt.distFile);
            }

            if (!opt.noUpdate && mf != null) {
                update(run, mf, opt);
            } else if (!Files.exists(run.resolve("charuncore-core.jar"))) {
                die("本地没有运行包，且已禁用更新。请去掉 --no-update 后重试。");
            }

            if (opt.checkOnly) {
                System.out.println("[启动器] 检查完成（--check 模式，不启动服务端）。");
                return;
            }
            launch(run, mf, opt.serverArgs);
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
                    ? httpGet(opt.manifest) : Files.readString(Paths.get(opt.manifest));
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
            String st = Files.readString(stateFile, StandardCharsets.UTF_8);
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

        System.out.println("[启动器] 安装/更新到 " + mf.version + " …");
        Path tmpZip = run.resolve(".download.tmp");
        byte[] digest = null;
        long size = -1;

        if (opt.distFile != null) {
            Files.copy(opt.distFile, tmpZip, StandardCopyOption.REPLACE_EXISTING);
            digest = sha256(tmpZip);
            size = Files.size(tmpZip);
        } else {
            List<String> urls = mf.distUrls();
            Exception last = null;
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
                System.out.println("[启动器] 第 " + attempt + " 轮下载失败，重试…");
            }
            if (last != null) throw last;
        }

        System.out.println("[启动器] 校验通过（" + (size / MIB) + " MB, sha256 "
                + hex(digest).substring(0, 16) + "…）");

        // 解压到暂存目录（防 zip slip），再整体替换受管目录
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
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(stage)) {
            for (Path p : ds) {
                Path target = run.resolve(p.getFileName().toString());
                Files.move(p, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        deleteRecursively(stage);
        Files.deleteIfExists(tmpZip);

        String state = "{\n  \"version\": \"" + mf.version + "\",\n  \"sha256\": \""
                + hex(digest) + "\",\n  \"installedAt\": \"" + java.time.Instant.now() + "\"\n}\n";
        Files.writeString(stateFile, state, StandardCharsets.UTF_8);
        System.out.println("[启动器] 安装完成。");
    }

    // ------------------------------------------------------------------ 启动

    private static void launch(Path run, Manifest mf, String[] serverArgs) throws Exception {
        String java = javaExecutable();
        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        List<String> jvm = mf != null ? mf.jvmArgs : List.of("-Xms1G", "-Xmx4G");
        cmd.addAll(jvm);
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-Dsun.stdout.encoding=UTF-8");
        cmd.add("-Dsun.stderr.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(run.resolve("charuncore-core.jar") + File.pathSeparator
                + run.resolve("lib") + File.separator + "*");
        cmd.add(mf != null ? mf.mainClass : "com.CharunCore.server.Main");
        cmd.addAll(Arrays.asList(serverArgs));

        System.out.println("[启动器] 启动服务端…（工作目录 " + run + "）");
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(run.toFile()).inheritIO();
        int code = pb.start().waitFor();
        System.out.println("[启动器] 服务端退出，code=" + code);
        System.exit(code);
    }

    private static String javaExecutable() {
        String home = System.getProperty("java.home");
        Path p = Paths.get(home, "bin", isWindows() ? "java.exe" : "java");
        return Files.exists(p) ? p.toString() : "java";
    }

    // ------------------------------------------------------------------ 工具

    /**
     * 构造 HttpClient，并**尊重环境变量代理**（HTTPS_PROXY / HTTP_PROXY / ALL_PROXY）。
     *
     * <p>Java 的 HttpClient 默认不读环境变量；在需要代理才能访问 GitHub 的网络里，
     * 不显式设置就会一直卡到超时（表现为"启动器没反应"）。
     */
    private static HttpClient httpClient(Duration connectTimeout) {
        HttpClient.Builder b = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(connectTimeout);
        ProxySelector ps = proxyFromEnv();
        if (ps != null) b.proxy(ps);
        return b.build();
    }

    private static ProxySelector proxyFromEnv() {
        String p = firstNonEmpty(System.getenv("HTTPS_PROXY"), System.getenv("https_proxy"),
                System.getenv("HTTP_PROXY"), System.getenv("http_proxy"),
                System.getenv("ALL_PROXY"), System.getenv("all_proxy"));
        if (p == null) {
            String host = System.getProperty("https.proxyHost");
            String port = System.getProperty("https.proxyPort", "80");
            if (host != null) p = "http://" + host + ":" + port;
        }
        if (p == null || p.isBlank()) return null;
        try {
            String v = p.contains("://") ? p : "http://" + p;
            URI u = URI.create(v);
            if (u.getHost() == null) return null;
            int port = u.getPort() > 0 ? u.getPort() : 80;
            InetSocketAddress addr = new InetSocketAddress(u.getHost(), port);
            final String noProxy = nz(System.getenv("NO_PROXY")).toLowerCase(Locale.ROOT);
            return new ProxySelector() {
                @Override public List<Proxy> select(URI uri) {
                    String h = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                    if (h.equals("localhost") || h.equals("127.0.0.1") || h.equals("::1")
                            || noProxy.contains(h)) {
                        return List.of(Proxy.NO_PROXY);
                    }
                    return List.of(new Proxy(Proxy.Type.HTTP, addr));
                }
                @Override public void connectFailed(URI uri, SocketAddress sa, IOException ioe) { }
            };
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && !v.isBlank()) return v;
        return null;
    }

    private static Path jarDir() throws Exception {
        URI uri = CharunLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        Path p = Paths.get(uri);
        return Files.isDirectory(p) ? p : p.getParent();
    }

    private static String httpGet(String url) throws Exception {
        HttpClient c = httpClient(Duration.ofSeconds(15));
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", "CharunLauncher/1.0")
                .header("Accept", "application/json, text/plain, */*")
                .GET().build();
        HttpResponse<String> r = c.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode() + " @ " + url);
        return r.body();
    }

    private static void download(String url, Path out, long expectSize) throws Exception {
        HttpClient c = httpClient(Duration.ofSeconds(20));
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(30))
                .header("User-Agent", "CharunLauncher/1.0")
                .GET().build();
        HttpResponse<InputStream> r = c.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode());
        long total = r.headers().firstValueAsLong("content-length").orElse(expectSize);
        try (InputStream in = new BufferedInputStream(r.body());
             OutputStream os = new BufferedOutputStream(Files.newOutputStream(out))) {
            byte[] buf = new byte[1 << 16];
            long done = 0;
            int lastPct = -1;
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                if (total > 0) {
                    int pct = (int) (done * 100 / total);
                    if (pct != lastPct && pct % 5 == 0) {
                        System.out.print("\r[启动器]   " + pct + "%  " + (done / MIB) + "/"
                                + (total / MIB) + " MB");
                        lastPct = pct;
                    }
                }
            }
            System.out.println();
        }
    }

    private static int unzip(Path zip, Path dest) throws IOException {
        int count = 0;
        try (ZipInputStream zis = new ZipInputStream(
                new BufferedInputStream(Files.newInputStream(zip)))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName().replace('\\', '/');
                if (name.startsWith("/") || name.contains("..")) {
                    throw new IOException("运行包含非法路径: " + name);
                }
                // `jar` 工具会给 zip 塞 META-INF/MANIFEST.MF，和运行包无关
                if (name.equals("META-INF/") || name.startsWith("META-INF/")) {
                    continue;
                }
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
        }
        return count;
    }

    private static byte[] sha256(Path p) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(p)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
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
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(p)) {
                for (Path c : ds) deleteRecursively(c);
            }
        }
        Files.deleteIfExists(p);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String nz(String s) { return s == null ? "" : s; }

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
        List<String> jvmArgs = List.of("-Xms1G", "-Xmx4G");
        List<String> urls = new ArrayList<>();

        List<String> distUrls() { return urls; }

        /** 本地 zip 的合成清单（--dist-file 离线模式）。 */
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
            if (sz != null) m.size = Long.parseLong(sz.trim());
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
                List<String> a = new ArrayList<>();
                for (String s : jvm.split("\"")) if (s.trim().startsWith("-")) a.add(s.trim());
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

        /** 极简 JSON 取值：找 "key": "value" / "key": 123（够用即可，不引第三方库）。 */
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
                        sb.append(n); k++;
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
        boolean noUpdate, force, checkOnly, showVersion;
        String[] serverArgs = new String[0];

        static Options parse(String[] a) {
            Options o = new Options();
            List<String> rest = new ArrayList<>();
            for (int i = 0; i < a.length; i++) {
                switch (a[i]) {
                    case "--dir" -> o.dir = Paths.get(a[++i]);
                    case "--dist-file" -> o.distFile = Paths.get(a[++i]);
                    case "--manifest" -> o.manifest = a[++i];
                    case "--no-update" -> o.noUpdate = true;
                    case "--force" -> o.force = true;
                    case "--check" -> o.checkOnly = true;
                    case "--version" -> o.showVersion = true;
                    case "--" -> {
                        rest.addAll(Arrays.asList(a).subList(i + 1, a.length));
                        i = a.length;
                    }
                    default -> rest.add(a[i]);
                }
            }
            o.serverArgs = rest.toArray(new String[0]);
            return o;
        }
    }

    private CharunLauncher() {}
}
