package org.lumina.lab;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.os.Process;
import android.system.Os;
import android.util.Log;

import com.github.luben.zstd.ZstdInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;

public final class SmokeInstrumentation extends Instrumentation {
    private static final String TAG = "LuminaSmoke";
    private static final String RELEASE =
            "https://github.com/KudoPixel/lumina-packages-v2/releases/download/";
    private Bundle arguments;
    private PrintWriter log;
    private Path root;
    private Path work;
    private Path home;
    private int failures;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args;
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            Path files = context.getFilesDir().toPath();
            log = new PrintWriter(Files.newBufferedWriter(files.resolve("smoke.log"),
                    StandardCharsets.UTF_8));
            root = Files.createTempDirectory(files, "lumina-");
            work = Files.createDirectory(root.resolve("smoke-work"));
            home = Files.createDirectory(root.resolve("smoke-home"));
            line("uid=" + Process.myUid() + " targetSdk=" + context.getApplicationInfo().targetSdkVersion);
            if (Process.myUid() < 10000) throw new IOException("Expected ordinary app UID");
            String arch = Os.uname().machine;
            if (!Process.is64Bit() || !(arch.equals("x86_64") || arch.equals("aarch64")))
                throw new IOException("Unsupported process architecture: " + arch);
            if (!arch.equals(arguments.getString("bootstrapArch", "")))
                throw new IOException("Bootstrap architecture does not match guest: " + arch);
            line("architecture=" + arch);
            line("installation root=" + root);
            Path archive = work.resolve("lumina-bootstrap.tar.zst");
            download(archive, arch, arguments.getString("bootstrapSha256", ""));
            extract(archive);
            Files.delete(archive);
            must(run("pacman-version", 120, bin("pacman"), "--version"), "Pacman startup");
            must(run("pacman-sync", 600, bin("pacman"), "-Syu", "--noconfirm"), "Repository synchronization");

            test("python", false, () -> {
                write("hello.py", "print('LUMINA_PYTHON_OK')\n");
                expect(run("python", 180, bin("python"), "hello.py"), "LUMINA_PYTHON_OK");
            });
            test("clang", false, () -> {
                write("hello.c", "#include <stdio.h>\nint main(void){puts(\"LUMINA_C_OK\");return 0;}\n");
                must(run("clang", 240, bin("clang"), "hello.c", "-o", "hello-c"), "C compile");
                expect(run("c-execute", 120, work.resolve("hello-c").toString()), "LUMINA_C_OK");
                write("hello.cpp", "#include <iostream>\nint main(){std::cout << \"LUMINA_CPP_OK\" << std::endl;}\n");
                must(run("clang++", 240, bin("clang++"), "hello.cpp", "-o", "hello-cpp"), "C++ compile");
                expect(run("cpp-execute", 120, work.resolve("hello-cpp").toString()), "LUMINA_CPP_OK");
            });
            test("openjdk-25", false, () -> {
                write("Hello.java", "public class Hello { public static void main(String[] args) { System.out.println(\"LUMINA_JAVA_OK\"); } }\n");
                String javaHome = root.resolve("lib/jvm/java-25-openjdk/bin").toString();
                must(run("javac", 300, javaHome + "/javac", "Hello.java"), "Java compile");
                expect(run("java", 300, javaHome + "/java", "-cp", ".", "Hello"), "LUMINA_JAVA_OK");
            });
            test("cmake", false, () -> {
                write("CMakeLists.txt", "cmake_minimum_required(VERSION 3.10)\nproject(LuminaSmoke NONE)\nmessage(STATUS \"LUMINA_CMAKE_OK\")\n");
                expect(run("cmake", 180, bin("cmake"), "-S", ".", "-B", "cmake-build"), "LUMINA_CMAKE_OK");
            });
            test("git", false, () -> {
                must(run("git-init", 120, bin("git"), "init", "git-smoke"), "Git init");
                must(run("git-add", 120, bin("git"), "-C", "git-smoke", "add", "."), "Git add");
                must(run("git-commit", 120, bin("git"), "-C", "git-smoke",
                        "-c", "user.name=Lumina Smoke", "-c", "user.email=smoke@example.invalid",
                        "commit", "--allow-empty", "-m", "LUMINA_GIT_OK"), "Git commit");
                expect(run("git-log", 120, bin("git"), "-C", "git-smoke", "log", "-1", "--format=%s"), "LUMINA_GIT_OK");
            });
            test("nodejs", true, () ->
                    expect(run("node", 180, bin("node"), "-e", "console.log('LUMINA_NODE_OK')"), "LUMINA_NODE_OK"));
            test("php", true, () ->
                    expect(run("php", 180, bin("php"), "-r", "echo 'LUMINA_PHP_OK', PHP_EOL;"), "LUMINA_PHP_OK"));
            test("go", true, () -> {
                write("hello.go", "package main\nimport \"fmt\"\nfunc main(){fmt.Println(\"LUMINA_GO_OK\")}\n");
                must(run("go-build", 300, bin("go"), "build", "-o", "hello-go", "hello.go"), "Go compile");
                expect(run("go-execute", 120, work.resolve("hello-go").toString()), "LUMINA_GO_OK");
            });
            run("installed-packages", 120, bin("pacman"), "-Q");
            if (failures != 0) throw new IOException(failures + " package test(s) failed");
            line("RESULT PASS");
            result.putString("result", "PASS");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            line("RESULT FAIL: " + error);
            if (log != null) error.printStackTrace(log);
            Log.e(TAG, "Test failed", error);
            result.putString("result", "FAIL");
            result.putString("error", error.toString());
            finish(Activity.RESULT_CANCELED, result);
        } finally {
            if (log != null) log.close();
        }
    }

    private void line(String text) {
        Log.i(TAG, text);
        if (log != null) { log.println(text); log.flush(); }
        Bundle status = new Bundle();
        status.putString("stream", text + "\n");
        sendStatus(0, status);
    }

    private String bin(String name) {
        return root.resolve("bin").resolve(name).toString();
    }

    private void write(String name, String contents) throws IOException {
        Files.write(work.resolve(name), contents.getBytes(StandardCharsets.UTF_8));
    }

    private void download(Path output, String arch, String expected) throws Exception {
        if (!expected.matches("[a-fA-F0-9]{64}")) throw new IOException("Missing verified bootstrap digest");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        HttpsURLConnection connection = (HttpsURLConnection) new URL(RELEASE + arch + "/lumina-bootstrap.tar.zst").openConnection();
        connection.setConnectTimeout(30000);
        connection.setReadTimeout(120000);
        line("Downloading signed bootstrap from Lumina release");
        try (InputStream in = connection.getInputStream(); OutputStream out = Files.newOutputStream(output)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
                out.write(buffer, 0, count);
            }
        } finally { connection.disconnect(); }
        StringBuilder actual = new StringBuilder();
        for (byte b : digest.digest()) actual.append(String.format(Locale.ROOT, "%02x", b & 255));
        if (!actual.toString().equalsIgnoreCase(expected)) throw new IOException("Bootstrap digest mismatch: " + actual);
        line("Bootstrap SHA-256 verified: " + actual);
    }

    private Path safePath(String name) throws IOException {
        Path relative = Paths.get(name);
        if (relative.isAbsolute()) throw new IOException("Absolute archive path: " + name);
        Path path = root.resolve(relative).normalize();
        if (!path.startsWith(root)) throw new IOException("Archive path outside installation: " + name);
        Path parent = path.getParent();
        if (!path.equals(root) && parent != null && !parent.toFile().getCanonicalFile().toPath().startsWith(root.toFile().getCanonicalFile().toPath()))
            throw new IOException("Archive parent escapes installation: " + name);
        return path;
    }

    private void extract(Path archive) throws Exception {
        List<TarArchiveEntry> links = new ArrayList<>();
        Map<Path, Integer> directories = new LinkedHashMap<>();
        int entries = 0;
        try (InputStream file = Files.newInputStream(archive);
             ZstdInputStream zstd = new ZstdInputStream(new BufferedInputStream(file));
             TarArchiveInputStream tar = new TarArchiveInputStream(zstd)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                Path path = safePath(entry.getName());
                if (path.equals(root)) continue;
                if (entry.isSymbolicLink() || entry.isLink()) { links.add(entry); continue; }
                if (entry.isDirectory()) {
                    Files.createDirectories(path);
                    directories.put(path, entry.getMode() & 0777);
                } else if (entry.isFile()) {
                    Files.createDirectories(path.getParent());
                    try (OutputStream out = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW)) {
                        byte[] buffer = new byte[65536];
                        int count;
                        while ((count = tar.read(buffer)) != -1) out.write(buffer, 0, count);
                    }
                    Os.chmod(path.toString(), entry.getMode() & 0777);
                } else {
                    throw new IOException("Unsupported archive entry: " + entry.getName());
                }
                entries++;
            }
        }
        for (TarArchiveEntry entry : links) {
            Path path = safePath(entry.getName());
            Files.createDirectories(path.getParent());
            if (entry.isSymbolicLink()) {
                Path target = Paths.get(entry.getLinkName());
                if (target.isAbsolute() || !path.getParent().resolve(target).normalize().startsWith(root))
                    throw new IOException("Symlink escapes installation: " + entry.getName());
                Files.createSymbolicLink(path, target);
            } else {
                Files.createLink(path, safePath(entry.getLinkName()));
            }
            entries++;
        }
        List<Path> paths = new ArrayList<>(directories.keySet());
        Collections.reverse(paths);
        for (Path path : paths) Os.chmod(path.toString(), directories.get(path));
        line("Extracted " + entries + " bootstrap entries");
    }

    private interface Check { void run() throws Exception; }

    private void test(String pkg, boolean optional, Check check) {
        try {
            Command availability = run(pkg + "-available", 120, bin("pacman"), "-Si", pkg);
            if (optional && availability.code != 0) {
                line("SKIP " + pkg + ": not found in synchronized repository");
                return;
            }
            must(availability, pkg + " availability");
            must(run(pkg + "-install", 900, bin("pacman"), "-S", "--needed", "--noconfirm", pkg), pkg + " install");
            check.run();
            line("PASS " + pkg);
        } catch (Exception error) {
            failures++;
            line("FAIL " + pkg + ": " + error);
        }
    }

    private static final class Command {
        final int code;
        final String output;
        Command(int code, String output) { this.code = code; this.output = output; }
    }

    private Command run(String name, long seconds, String... args) throws Exception {
        line("RUN " + name + ": " + Arrays.toString(args));
        long started = System.nanoTime();
        Path transcript = Files.createTempFile(work, "command-", ".log");
        ProcessBuilder builder = new ProcessBuilder(args);
        builder.directory(work.toFile()).redirectErrorStream(true).redirectOutput(transcript.toFile());
        Map<String, String> env = builder.environment();
        env.put("LUMINA_ROOT", root.toString());
        env.put("PATH", root.resolve("bin") + ":/system/bin:/system/xbin");
        env.put("LD_LIBRARY_PATH", root.resolve("lib").toString());
        env.put("HOME", home.toString());
        env.put("TMPDIR", work.toString());
        env.put("SSL_CERT_FILE", root.resolve("etc/ssl/certs/ca-certificates.crt").toString());
        env.put("JAVA_HOME", root.resolve("lib/jvm/java-25-openjdk").toString());
        env.put("CGO_ENABLED", "0");
        java.lang.Process child = builder.start();
        boolean finished = child.waitFor(seconds, TimeUnit.SECONDS);
        if (!finished) { child.destroyForcibly(); child.waitFor(10, TimeUnit.SECONDS); }
        String output = new String(Files.readAllBytes(transcript), StandardCharsets.UTF_8);
        Files.delete(transcript);
        for (String message : output.split("\n")) {
            if (!message.isEmpty()) line(message);
        }
        int code = finished ? child.exitValue() : 124;
        line("EXIT " + name + " code=" + code + " ms=" + (System.nanoTime() - started) / 1000000);
        return new Command(code, output);
    }

    private static void must(Command command, String operation) throws IOException {
        if (command.code != 0) throw new IOException(operation + " exited " + command.code);
    }

    private static void expect(Command command, String marker) throws IOException {
        must(command, marker);
        if (!command.output.contains(marker)) throw new IOException("Missing expected output: " + marker);
    }
}
