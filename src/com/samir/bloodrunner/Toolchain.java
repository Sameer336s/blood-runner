package com.samir.bloodrunner;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads and drives the Blood toolchain inside a proot'd Ubuntu rootfs.
 *
 * v4.4 fix: PROOT_NO_SECCOMP=1 must NOT be set. On modern Android kernels it
 * makes ptrace'ed syscalls such as execve/stat/mkdir fail with ENOSYS
 * ("Function not implemented"), which is what made dpkg abort with exit code
 * 100 during "Installing Clang". proot's default seccomp acceleration works.
 */
public class Toolchain {
    private static final String BLOOD_BASE = "https://github.com/anomalyco/blood/releases/download/v0.0.27";
    private static final String BLOOD_VERSION = "0.0.27";
    private static final String PROOT_URL = "https://github.com/proot-me/proot/releases/download/v5.3.0/proot-v5.3.0-aarch64-static";
    private static final String[] ROOTFS_FALLBACKS = {
            "ubuntu-base-24.04.5-base-arm64.tar.gz",
            "ubuntu-base-24.04.4-base-arm64.tar.gz",
            "ubuntu-base-24.04.3-base-arm64.tar.gz"
    };
    private static final String ROOTFS_INDEX = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/";
    private static final long SETUP_TIMEOUT_SEC = 0; // no limit for setup steps

    private final File dir;
    private final File rootfs;
    private final File proot;
    private final File tmp;
    private final File runDir;
    private boolean link2symlink = true;
    private volatile Listener logListener;

    public interface Listener {
        void onProgress(String stage, int percent);
        void onFinished(boolean ok, String message);
        void onLog(String line);
    }

    public static final class Run {
        public final int code;
        public final String out;
        Run(int code, String out) { this.code = code; this.out = out; }
    }

    public interface RunListener {
        void onOutput(String text);
        void onExit(int code, String message);
    }

    /** A running interactive Blood program (streaming output + stdin). */
    public static final class Session {
        private final Process process;
        private final OutputStream stdin;
        private volatile boolean stopped = false;

        Session(Process process) {
            this.process = process;
            this.stdin = process.getOutputStream();
        }

        public boolean isRunning() { return process.isAlive() && !stopped; }

        public void send(String data) {
            if (stopped) return;
            try {
                synchronized (this) {
                    stdin.write(data.getBytes(StandardCharsets.UTF_8));
                    stdin.flush();
                }
            } catch (IOException ignored) {
            }
        }

        public void stop() {
            if (stopped) return;
            stopped = true;
            try { synchronized (this) { stdin.close(); } } catch (IOException ignored) {}
            process.destroy();
            new Thread(() -> {
                try {
                    if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) process.destroyForcibly();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    process.destroyForcibly();
                }
            }).start();
        }
    }

    public Toolchain(Context context) {
        installProot(context);
        File filesDir = context.getApplicationContext().getFilesDir();
        this.dir = filesDir;
        this.rootfs = new File(filesDir, "rootfs");
        this.proot = new File(filesDir, "proot");
        this.tmp = new File(filesDir, "tmp");
        this.runDir = new File(rootfs, "root/run");
    }

    /** Copy the bundled proot + loader (and fips stub) out of assets, executable. */
    private static void installProot(Context context) {
        // Only copy when the app version changed: this runs on the UI thread at launch.
        File stamp = new File(context.getFilesDir(), "assets.stamp");
        String want = appVersion(context);
        if (want != null && want.equals(readSmall(stamp))
                && new File(context.getFilesDir(), "proot").length() > 100000) {
            return;
        }
        copyAsset(context, "proot");
        copyAsset(context, "loader");
        copyAsset(context, "fips");
        if (want != null) {
            try {
                FileOutputStream out = new FileOutputStream(stamp);
                out.write(want.getBytes(StandardCharsets.UTF_8));
                out.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String appVersion(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return null;
        }
    }

    private static String readSmall(File f) {
        if (!f.exists()) return null;
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 64)];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int n = in.read(b);
            in.close();
            return n <= 0 ? null : new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static void copyAsset(Context context, String name) {
        try {
            InputStream in = context.getAssets().open(name);
            File outFile = new File(context.getFilesDir(), name);
            outFile.delete();
            FileOutputStream out = new FileOutputStream(outFile);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.close();
            in.close();
            outFile.setReadable(true, false);
            outFile.setExecutable(true, false);
        } catch (IOException e) {
            Log.e("BloodRunner", "asset copy failed: " + name, e);
        }
    }

    /**
     * toybox tar (Android's /system/bin/tar) cannot create hard links on some
     * data partitions. Recreate each failed link as a symlink, like proot does.
     */
    static int repairLinks(File root, Run run) throws Exception {
        int code = run.code;
        if (code == 0) return code;
        Pattern p = Pattern.compile("^tar: can't link '(.+)' -> '(.+)': .*$");
        String[] lines = run.out.split("\n");
        int fixed = 0;
        for (String line : lines) {
            Matcher m = p.matcher(line);
            if (m.matches()) {
                File f = new File(root, m.group(1));
                f.delete();
                Os.symlink("/" + m.group(2), f.getAbsolutePath());
                fixed++;
            } else if (!line.equals("tar: had errors") && line.startsWith("tar:")) {
                return code;
            }
        }
        return fixed > 0 ? 0 : code;
    }

    /**
     * Check the real binary inside the toolchain dir, not the
     * /root/.blood/bin/blood symlink: guest-absolute symlinks like
     * -> /root/... are dangling when stat'ed from the Android host.
     */
    private boolean bloodInstalled() {
        return new File(new File(rootfs, "root/.blood/toolchains/v" + BLOOD_VERSION), "blood").exists();
    }

    public boolean isReady() {
        return proot.exists() && proot.length() > 100000
                && new File(rootfs, "bin/bash").exists()
                && bloodInstalled();
    }

    public boolean hasRootfs() {
        return new File(rootfs, "bin/bash").exists();
    }

    public boolean hasClang() {
        return new File(rootfs, "usr/bin/clang").exists()
                || new File(rootfs, "usr/bin/clang-18").exists()
                || new File(rootfs, "usr/bin/clang-17").exists()
                || new File(rootfs, "usr/bin/clang-16").exists();
    }

    // ───────────────────────────── setup ─────────────────────────────

    public void setUp(final Listener listener) {
        this.logListener = listener;
        new Thread(() -> {
            try {
                tmp.mkdirs();
                dir.mkdirs();

                if (!proot.exists() || proot.length() < 100000) {
                    downloadWithRetry(PROOT_URL, proot, listener, "Downloading proot", 0, 2);
                    proot.setExecutable(true, false);
                }

                if (!hasRootfs()) {
                    listener.onProgress("Resolving Ubuntu base", 1);
                    List<String> urls = new ArrayList<>();
                    String resolved = resolveRootfsUrl();
                    if (resolved != null) urls.add(resolved);
                    for (String f : ROOTFS_FALLBACKS) urls.add(ROOTFS_INDEX + f);

                    File file = new File(dir, "rootfs.tar.gz");
                    Exception last = null;
                    boolean ok = false;
                    for (String url : urls) {
                        try {
                            log("Trying " + url);
                            downloadWithRetry(url, file, listener, "Downloading Ubuntu base", 2, 13);
                            ok = true;
                            break;
                        } catch (Exception e) {
                            last = e;
                            log("Failed: " + e.getMessage());
                        }
                    }
                    if (!ok) throw new IOException("Rootfs download failed: " + last.getMessage());

                    listener.onProgress("Unpacking Ubuntu base", 15);
                    rootfs.mkdirs();
                    Run r = runProcess(tarCommand(file), SETUP_TIMEOUT_SEC);
                    if (repairLinks(rootfs, r) != 0) {
                        throw new IOException("Unpacking failed (tar exit " + r.code + ")");
                    }
                    file.delete();
                }

                writeText(new File(rootfs, "etc/resolv.conf"),
                        "nameserver 1.1.1.1\nnameserver 8.8.8.8\noptions timeout:3 attempts:3\n");
                new File(rootfs, "root").mkdirs();
                new File(rootfs, "tmp").mkdirs();

                if (!hasClang()) {
                    listener.onProgress("Installing Clang (about 5 minutes)", 20);
                    IOException last = null;
                    for (int attempt = 1; attempt <= 2; attempt++) {
                        try {
                            installClang(attempt > 1);
                            last = null;
                            break;
                        } catch (IOException e) {
                            last = e;
                            log("Clang attempt " + attempt + " failed: " + e.getMessage());
                            listener.onProgress("Retrying Clang install", 20);
                        }
                    }
                    if (last != null) throw last;
                }

                prootExecChecked("mkdir -p /root/.cache/blood && chmod 700 /root/.cache/blood");

                if (!bloodInstalled()) {
                    listener.onProgress("Installing Blood", 75);
                    Run r = prootWithFallback(bloodInstallScript(), SETUP_TIMEOUT_SEC);
                    if (r.code != 0) {
                        throw new IOException("Blood install failed (exit " + r.code + "):\n" + tail(r.out));
                    }
                }

                listener.onProgress("Ready", 100);
                listener.onFinished(true, "Blood is ready");
            } catch (Exception e) {
                String m = e.getMessage() != null ? e.getMessage() : e.toString();
                listener.onFinished(false, m);
            } finally {
                logListener = null;
            }
        }).start();
    }

    private void installClang(boolean cleanLists) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("export DEBIAN_FRONTEND=noninteractive; export HOME=/root; ");
        if (cleanLists) sb.append("rm -rf /var/lib/apt/lists/*; ");
        sb.append("mkdir -p /var/lib/dpkg/updates /var/lib/dpkg/info /var/lib/dpkg/triggers ")
          .append("/var/lib/dpkg/alternatives /var/log/apt /tmp; ")
          .append("chmod 755 /var/lib/dpkg /var/lib/dpkg/updates /var/lib/dpkg/info 2>/dev/null; ")
          .append("chmod a+r /etc/apt/trusted.gpg.d/* /usr/share/keyrings/* 2>/dev/null; ")
          .append("mkdir -p /etc/apt/apt.conf.d; ")
          .append("echo 'APT::Sandbox::User \"root\";' > /etc/apt/apt.conf.d/99-proot; ")
          .append("echo 'Acquire::Retries \"5\";' > /etc/apt/apt.conf.d/99-retries; ")
          .append("echo 'Acquire::http::Timeout \"30\";' >> /etc/apt/apt.conf.d/99-retries; ")
          .append("echo 'Acquire::https::Timeout \"30\";' >> /etc/apt/apt.conf.d/99-retries; ")
          .append("dpkg --configure -a >/dev/null 2>&1 || true; ")
          .append("apt-get -f install -y --no-install-recommends >/dev/null 2>&1 || true; ")
          .append("apt-get update -o Acquire::ForceIPv4=true || exit 1; ")
          .append("apt-get install -y --no-install-recommends -o Dpkg::Options::=--force-confnew ")
          .append("clang curl ca-certificates");
        Run r = prootWithFallback(sb.toString(), SETUP_TIMEOUT_SEC);
        if (r.code != 0) {
            throw new IOException("Clang install failed (exit " + r.code + "):\n" + tail(r.out));
        }
    }

    private Run prootWithFallback(String script, long timeoutSec) throws IOException {
        Run r = proot(script, timeoutSec);
        if (r.code == 0) return r;
        link2symlink = !link2symlink;
        Run r2 = proot(script, timeoutSec);
        if (r2.code == 0) return r2;
        link2symlink = !link2symlink;
        return r2;
    }

    private String bloodInstallScript() {
        return "set -e; ver=" + BLOOD_VERSION + "; host=linux-arm64; arch=blood-$ver-$host.tar.gz; base=" + BLOOD_BASE
                + "; rm -rf /tmp/bd; mkdir -p /root/.blood/toolchains/v$ver /root/.blood/bin /tmp/bd; "
                + "echo \"Downloading Blood $ver (about 140 MB)...\"; "
                + "ok=0; i=0; while [ $i -lt 10 ]; do i=$((i+1)); "
                + "curl -fsSL -C - --retry 3 --retry-all-errors --connect-timeout 30 --speed-time 30 --speed-limit 1024 -o /tmp/bd/$arch $base/$arch && { ok=1; break; }; "
                + "echo \"Blood download attempt $i failed, retrying...\"; sleep 2; done; [ $ok = 1 ]; "
                + "curl -fsSL --retry 8 --retry-all-errors --connect-timeout 30 -o /tmp/bd/SHA256SUMS.txt $base/SHA256SUMS.txt; "
                + "cd /tmp/bd && grep \"  $arch$\" SHA256SUMS.txt | sha256sum -c -; "
                + "echo \"Extracting Blood...\"; "
                + "tar -xzf /tmp/bd/$arch -C /root/.blood/toolchains/v$ver; "
                + "ln -sfn toolchains/v$ver /root/.blood/default; "
                + "ln -sfn ../default/blood /root/.blood/bin/blood; "
                + "rm -rf /tmp/bd; /root/.blood/bin/blood --version";
    }

    private String resolveRootfsUrl() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(ROOTFS_INDEX).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "BloodRunner/4.4");
            if (c.getResponseCode() / 100 == 2) {
                InputStream in = c.getInputStream();
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0 && buf.size() < 500000) buf.write(b, 0, n);
                in.close();
                Matcher m = Pattern.compile("ubuntu-base-([0-9]+(?:\\.[0-9]+)*)-base-arm64\\.tar\\.gz")
                        .matcher(buf.toString(StandardCharsets.UTF_8.name()));
                String best = null;
                long bestScore = -1;
                while (m.find()) {
                    long s = versionScore(m.group(1));
                    if (s > bestScore) { best = m.group(0); bestScore = s; }
                }
                if (best != null) return ROOTFS_INDEX + best;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static long versionScore(String v) {
        long score = 0;
        for (String part : v.split("\\.")) {
            long p = 0;
            for (int i = 0; i < part.length(); i++) {
                char ch = part.charAt(i);
                if (ch >= '0' && ch <= '9') p = p * 10 + (ch - '0');
            }
            score = score * 100 + p;
        }
        return score;
    }

    // ───────────────────────────── running ─────────────────────────────

    /** Start a program with live streaming output and an open stdin pipe. */
    public Session startProgram(String source, RunListener listener) throws IOException {
        runDir.mkdirs();
        File f = new File(runDir, "runner.blood");
        writeText(f, source);
        return start("/root/.blood/bin/blood run /root/run/runner.blood", listener);
    }

    /** Run one shell command inside the Linux rootfs (used by the Terminal tab). */
    public Session startShell(String command, RunListener listener) throws IOException {
        runDir.mkdirs();
        return start("export PATH=/root/.blood/bin:$PATH; cd /root/run; " + command, listener);
    }

    private Session start(String script, RunListener listener) throws IOException {
        Process p = buildProcess(prootCommand(script)).start();
        final Session session = new Session(p);
        Thread reader = new Thread(() -> {
            String error = null;
            try (InputStreamReader in = new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buf = new char[2048];
                int n;
                while ((n = in.read(buf)) > 0) {
                    listener.onOutput(new String(buf, 0, n));
                }
            } catch (IOException e) {
                if (p.isAlive()) error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            int code;
            try {
                code = p.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                code = -1;
            }
            listener.onExit(code, error);
        }, "blood-program");
        reader.setDaemon(true);
        reader.start();
        return session;
    }

    public String version() {
        if (!isReady()) return null;
        try {
            String out = proot("/root/.blood/bin/blood --version", 30).out.trim();
            int i = out.indexOf('\n');
            if (i > 0) out = out.substring(0, i);
            return out.isEmpty() ? null : out;
        } catch (Exception e) {
            return null;
        }
    }

    // ───────────────────────────── processes ─────────────────────────────

    private Run proot(String script, long timeoutSec) throws IOException {
        return runProcess(prootCommand(script), timeoutSec);
    }

    private void prootExecChecked(String script) throws IOException {
        Run r = proot(script, SETUP_TIMEOUT_SEC);
        if (r.code != 0) throw new IOException("proot command failed (exit " + r.code + "):\n" + tail(r.out));
    }

    private String[] prootCommand(String script) {
        List<String> a = new ArrayList<>();
        a.add(proot.getAbsolutePath());
        if (link2symlink) a.add("--link2symlink");
        a.add("-0");
        a.add("-r"); a.add(rootfs.getAbsolutePath());
        addBinding(a, "/dev");
        addBinding(a, "/proc");
        addBinding(a, "/sys");
        addBinding(a, new File(dir, "fips").getAbsolutePath() + ":/proc/sys/crypto/fips_enabled");
        addBinding(a, "/dev/urandom:/dev/random");
        addBinding(a, "/proc/self/fd:/dev/fd");
        a.add("-w"); a.add("/root");
        a.add("/usr/bin/env");
        a.add("-i");
        a.add("HOME=/root");
        a.add("BLOOD_CACHE_DIR=/root/.cache/blood");
        a.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        a.add("TERM=xterm");
        a.add("LANG=C.UTF-8");
        a.add("/bin/bash");
        a.add("-c");
        a.add(script);
        return a.toArray(new String[0]);
    }

    /** Only bind paths that exist — proot warns (and sometimes fails) on missing sources. */
    private void addBinding(List<String> args, String binding) {
        String src = binding.contains(":") ? binding.substring(0, binding.indexOf(':')) : binding;
        if (new File(src).exists()) {
            args.add("-b");
            args.add(binding);
        } else {
            log("proot: skipping missing binding " + binding);
        }
    }

    private String[] tarCommand(File file) {
        return new String[]{"/system/bin/tar", "-xzf", file.getAbsolutePath(), "-C", rootfs.getAbsolutePath()};
    }

    private ProcessBuilder buildProcess(String[] cmd) {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        // IMPORTANT: do NOT set PROOT_NO_SECCOMP=1. On modern Android kernels that
        // makes proot/ptrace return ENOSYS for several syscalls (execve, mkdir,
        // getcwd), which breaks dpkg/apt with exit code 100.
        pb.environment().remove("PROOT_NO_SECCOMP");
        pb.environment().put("PROOT_TMP_DIR", tmp.getAbsolutePath());
        pb.environment().put("PROOT_LOADER", new File(dir, "loader").getAbsolutePath());
        pb.redirectErrorStream(true);
        return pb;
    }

    private Run runProcess(String[] cmd, long timeoutSec) throws IOException {
        Process p = buildProcess(cmd).start();

        StringBuilder out = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = br.readLine()) != null) {
            if (out.length() < 200000) out.append(line).append('\n');
            if (!line.trim().isEmpty()) log(line);
        }

        boolean finished;
        try {
            if (timeoutSec > 0) {
                finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            } else {
                p.waitFor();
                finished = true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Run(-1, "interrupted");
        }
        if (!finished) {
            p.destroyForcibly();
            return new Run(-1, "timed out after " + timeoutSec + "s");
        }
        return new Run(p.exitValue(), out.toString());
    }

    // ───────────────────────────── downloading ─────────────────────────────

    private void downloadWithRetry(String url, File dest, Listener listener, String stage,
                                   int from, int to) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                download(url, dest, listener, stage, from, to);
                return;
            } catch (IOException e) {
                last = e;
                log("Download attempt " + attempt + " failed: " + e.getMessage());
                if (attempt < 3) {
                    try { Thread.sleep(1500L * attempt); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }
        throw last;
    }

    private void download(String urlStr, File file, Listener listener, String stage,
                          int from, int to) throws IOException {
        File part = new File(file.getAbsolutePath() + ".part");
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "BloodRunner/4.4");
        int code = c.getResponseCode();
        if (code / 100 != 2) {
            throw new IOException("HTTP " + code + " for " + urlStr);
        }
        long len = c.getContentLength();
        InputStream in = c.getInputStream();
        FileOutputStream out = new FileOutputStream(part);
        try {
            byte[] b = new byte[65536];
            int lastPct = -1;
            long total = 0;
            int n;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
                total += n;
                if (len > 0) {
                    int pct = from + (int) (((long) (to - from) * total) / len);
                    if (pct != lastPct) {
                        listener.onProgress(stage + "  " + (total / 1048576) + " MB", pct);
                        lastPct = pct;
                    }
                } else {
                    listener.onProgress(stage + "  " + (total / 1048576) + " MB", from);
                }
            }
        } finally {
            try { out.close(); } catch (IOException ignored) {}
            try { in.close(); } catch (IOException ignored) {}
        }
        if (file.exists()) file.delete();
        if (!part.renameTo(file)) throw new IOException("Could not save " + file.getName());
    }

    // ───────────────────────────── helpers ─────────────────────────────

    private void log(String line) {
        Listener l = logListener;
        if (l != null) {
            try { l.onLog(line); } catch (Exception ignored) {}
        }
    }

    private static String tail(String s) {
        String[] lines = s.trim().split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, lines.length - 12); i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            if (t.length() > 200) t = t.substring(0, 200);
            sb.append(t);
        }
        String out = sb.toString();
        return out.length() > 900 ? out.substring(out.length() - 900) : out;
    }

    private static void writeText(File file, String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
    }
}
