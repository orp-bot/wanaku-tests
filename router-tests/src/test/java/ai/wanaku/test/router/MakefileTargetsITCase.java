package ai.wanaku.test.router;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Makefile development targets of wanaku-ai/wanaku#2461 that do not start the server.
 *
 * <p>Each test runs {@code make} in a copy of the Makefile and the WASM action sources, so it starts without build
 * output and does not change the Wanaku checkout.
 */
@Timeout(600)
class MakefileTargetsITCase {
    private static final List<String> WASM_MODULES =
            List.of("assembly_filter_action.wasm", "opa_allow_action.wasm", "safety_review_action.wasm");
    /** Magic number, then the version and layer of a component. A core module has 01 00 00 00 instead. */
    private static final byte[] WASM_COMPONENT_HEADER = {0x00, 'a', 's', 'm', 0x0d, 0x00, 0x01, 0x00};

    private static final Set<String> BUILD_OUTPUT_DIRECTORIES = Set.of("target", "dist");

    @TempDir
    private Path workspace;

    @TempDir
    private Path scratch;

    private final Map<String, String> environment = new HashMap<>();

    private record MakeResult(int exitCode, String output) {}

    @BeforeEach
    void copyMakefileAndActionSources() throws IOException {
        Path checkout = WanakuCheckout.requireWithDevTargets();
        Files.copy(checkout.resolve("Makefile"), workspace.resolve("Makefile"));
        copySources(checkout.resolve("actions"), workspace.resolve("actions"));
        // The actions build against the WIT of the evaluator crate.
        copySources(checkout.resolve("features/evaluator/wit"), workspace.resolve("features/evaluator/wit"));
    }

    @Test
    void helpIsTheDefaultGoalAndListsTheTargetsWithDescriptions() throws Exception {
        MakeResult help = make("help");

        assertThat(help.exitCode()).as(help.output()).isZero();
        assertThat(make()).isEqualTo(help);
        for (String target : List.of(
                "ui",
                "build",
                "build-image",
                "build-image-headless",
                "clean-ui",
                "clean",
                "wasm",
                "minimal-config",
                "run-dev",
                "run-minimal",
                "help")) {
            assertThat(help.output()).containsPattern("(?m)^ +" + target + " +\\S.*$");
        }
    }

    @Test
    void helpListsATargetAddedLater() throws Exception {
        Files.writeString(
                workspace.resolve("Makefile"),
                "\nadded-later:  ## Description of the added target\n\t@true\n",
                StandardOpenOption.APPEND);

        assertThat(make("help").output()).containsPattern("(?m)^ +added-later +Description of the added target$");
    }

    @Test
    void minimalConfigReplacesAnOldFileAndLeavesNoTemporaryFile() throws Exception {
        Path tmpdir = Files.createDirectory(scratch.resolve("directory with spaces"));
        Path config = Files.writeString(tmpdir.resolve("minimal-wanaku.yaml"), "forwards: [stale]\n");
        environment.put("TMPDIR", tmpdir.toString());

        MakeResult result = make("minimal-config");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output()).contains("Created " + config);
        assertThat(config).content().startsWith("governance:\n").doesNotContain("stale");
        try (var files = Files.list(tmpdir)) {
            assertThat(files).containsExactly(config);
        }
    }

    @Test
    void minimalConfigFailsWhenTheTemporaryDirectoryDoesNotExist() throws Exception {
        Path missing = scratch.resolve("missing");
        environment.put("TMPDIR", missing.toString());

        MakeResult result = make("minimal-config");

        assertThat(result.exitCode()).as(result.output()).isNotZero();
        assertThat(result.output()).doesNotContain("Created ");
        assertThat(missing).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {"run-dev", "run-minimal"})
    void serverTargetsBindTheManagementApiToLoopbackByDefault(String target) throws Exception {
        MakeResult dryRun = make("--dry-run", target);

        assertThat(dryRun.exitCode()).as(dryRun.output()).isZero();
        assertThat(dryRun.output()).contains("WANAKU_MGMT_LISTEN=\"127.0.0.1:8080\" cargo run");
    }

    @Test
    void wasmExplainsHowToInstallMissingCargoComponent() throws Exception {
        useOnlyStubbedTools();

        MakeResult result = make("wasm");

        assertThat(result.exitCode()).as(result.output()).isNotZero();
        assertThat(result.output())
                .contains("ERROR: cargo-component is not installed.", "cargo install cargo-component")
                .doesNotContain("Building actions/");
        assertThat(workspace.resolve("actions/dist")).doesNotExist();
    }

    @Test
    void wasmExplainsHowToInstallTheMissingRustTarget() throws Exception {
        Path tools = useOnlyStubbedTools();
        writeTool(tools.resolve("cargo-component"), "exit 0");
        writeTool(tools.resolve("rustc"), "echo '" + scratch.resolve("missing-target-libdir") + "'");

        MakeResult result = make("wasm");

        assertThat(result.exitCode()).as(result.output()).isNotZero();
        assertThat(result.output())
                .contains("ERROR: Rust target wasm32-wasip1 is not installed.", "rustup target add wasm32-wasip1")
                .doesNotContain("Building actions/");
        assertThat(workspace.resolve("actions/dist")).doesNotExist();
    }

    @Test
    void wasmBuildsEveryActionAndThenReplacesOnlyOutdatedModules() throws Exception {
        WanakuCheckout.requireCommand("cargo", "component", "--version");
        Path dist = workspace.resolve("actions/dist");

        MakeResult firstBuild = make("wasm");

        assertThat(firstBuild.exitCode()).as(firstBuild.output()).isZero();
        assertThat(firstBuild.output()).doesNotContainPattern("generated \\d+ warning");
        assertBuiltModules(dist);

        Path current = dist.resolve("safety_review_action.wasm");
        FileTime oldTimestamp = FileTime.fromMillis(1_000_000_000_000L);
        Files.setLastModifiedTime(current, oldTimestamp);
        Files.writeString(dist.resolve("assembly_filter_action.wasm"), "outdated");
        Files.delete(dist.resolve("opa_allow_action.wasm"));

        MakeResult secondBuild = make("wasm");

        assertThat(secondBuild.exitCode()).as(secondBuild.output()).isZero();
        assertBuiltModules(dist);
        assertThat(Files.getLastModifiedTime(current))
                .as("an identical module keeps its timestamp, so Cargo does not rebuild the evaluator")
                .isEqualTo(oldTimestamp);
    }

    private void assertBuiltModules(Path dist) throws IOException {
        try (var modules = Files.list(dist)) {
            assertThat(modules.map(module -> module.getFileName().toString()))
                    .containsExactlyInAnyOrderElementsOf(WASM_MODULES);
        }
        for (String module : WASM_MODULES) {
            assertThat(Files.readAllBytes(dist.resolve(module))).as(module).startsWith(WASM_COMPONENT_HEADER);
        }
        try (var actions = Files.list(workspace.resolve("actions"))) {
            assertThat(actions.map(path -> path.getFileName().toString()))
                    .as("the staging directory is removed")
                    .noneMatch(name -> name.startsWith(".dist-stage"));
        }
    }

    /** Hides the installed Rust tools. The wasm target also looks in {@code $HOME/.cargo/bin}. */
    private Path useOnlyStubbedTools() throws IOException {
        Path tools = Files.createDirectory(scratch.resolve("tools"));
        environment.put("PATH", tools.toString());
        environment.put("HOME", scratch.toString());
        return tools;
    }

    private static void writeTool(Path tool, String command) throws IOException {
        Files.writeString(tool, "#!/bin/sh\n" + command + "\n");
        Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private MakeResult make(String... arguments) throws IOException, InterruptedException {
        Path log = Files.createTempFile(scratch, "make-", ".log");
        ProcessBuilder builder = new ProcessBuilder("make");
        builder.command().addAll(List.of(arguments));
        builder.directory(workspace.toFile());
        builder.environment().remove("DEV_MGMT_LISTEN");
        builder.environment().putAll(environment);
        builder.redirectErrorStream(true).redirectOutput(log.toFile());
        Process process = builder.start();
        try {
            assertThat(process.waitFor(5, TimeUnit.MINUTES))
                    .as("make %s must finish", String.join(" ", arguments))
                    .isTrue();
        } finally {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
        String withoutColors = Files.readString(log).replaceAll("\u001B\\[[0-9;]*m", "");
        return new MakeResult(process.exitValue(), withoutColors);
    }

    private static void copySources(Path source, Path destination) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                    throws IOException {
                if (BUILD_OUTPUT_DIRECTORIES.contains(directory.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(destination.resolve(source.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.copy(file, destination.resolve(source.relativize(file)));
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
