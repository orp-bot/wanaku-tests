package ai.wanaku.test.router;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ai.wanaku.test.WanakuTestConstants;
import ai.wanaku.test.client.EvaluatorClient;
import ai.wanaku.test.client.RawMcpClient;
import ai.wanaku.test.config.TestConfiguration;
import ai.wanaku.test.utils.PortUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/**
 * {@code make run-minimal} and {@code make run-dev} of wanaku-ai/wanaku#2461: each target builds and starts the server
 * from the Wanaku checkout, with the configuration that it names.
 */
@Timeout(900)
class MakefileServerITCase {
    private static final Logger LOG = LoggerFactory.getLogger(MakefileServerITCase.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int INFERENCE_PORT = 8083;
    private static final int A2A_PORT = 8084;

    @TempDir
    private Path persistDirectory;

    @TempDir
    private Path temporaryDirectory;

    private Path checkout;
    private MakeServerManager server;

    @BeforeEach
    void requireCheckoutAndFixedPorts() throws Exception {
        checkout = WanakuCheckout.requireWithDevTargets();
        WanakuCheckout.requireCommand("cargo", "component", "--version");

        Path binary = TestConfiguration.fromSystemProperties().getServerBinaryPath();
        boolean debugBuild = binary.toAbsolutePath().normalize().getParent().endsWith("debug");
        if (!debugBuild) {
            LOG.warn("Skipping Makefile server checks: {} is not a debug build, which 'cargo run' uses", binary);
        }
        assumeThat(debugBuild).as("A debug build of the server is required").isTrue();

        // Another server on these ports would answer the MCP requests of the test.
        int[] busyPorts = IntStream.of(MakeServerManager.MCP_PORT, INFERENCE_PORT, A2A_PORT)
                .filter(port -> !PortUtils.isPortAvailable(port))
                .toArray();
        if (busyPorts.length > 0) {
            LOG.warn("Skipping Makefile server checks: default server ports in use: {}", busyPorts);
        }
        assumeThat(busyPorts).as("The default server ports must be free").isEmpty();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void runMinimalStartsADenyingServerWithoutForwardsEvaluatorsOrPersistedState() throws Exception {
        startServer("run-minimal");

        assertThat(temporaryDirectory.resolve("minimal-wanaku.yaml")).isNotEmptyFile();
        assertThat(forwards()).isEmpty();
        assertThat(new EvaluatorClient(server.getBaseUrl(), null).listEvaluators())
                .isEmpty();
        assertFailSafePostureIsEnforcedOverMcp();

        server.stop();
        assertThat(persistDirectory)
                .as("run-minimal turns off the file persistence that the environment selects")
                .isEmptyDirectory();
    }

    @Test
    void runDevStartsTheServerWithTheRootConfigurationAndTheBuiltActions() throws Exception {
        startServer("run-dev");

        assertThat(server.getLogFile()).content().contains("WASM actions built into actions/dist/");
        assertThat(forwards())
                .extracting(forward -> forward.path("name").asText())
                .containsExactlyInAnyOrder("echo-mcp", "test-mcp");
        EvaluatorClient evaluators = new EvaluatorClient(server.getBaseUrl(), null);
        assertThat(evaluators.listEvaluators())
                .extracting(evaluator -> evaluator.path("name").asText())
                .containsExactly("safety-gate");
        assertThat(evaluators.status("default").path("state").asText())
                .as("the evaluator loads the WASM action that the target built")
                .isEqualTo("ready");
        assertFailSafePostureIsEnforcedOverMcp();
        assertThat(persistDirectory).as("run-dev keeps file persistence").isNotEmptyDirectory();
    }

    private void startServer(String target) throws Exception {
        server = new MakeServerManager(checkout, target);
        server.addEnvironmentVariable("TMPDIR", temporaryDirectory.toString());
        server.addEnvironmentVariable("WANAKU_PERSIST_BACKEND", "file");
        server.addEnvironmentVariable("WANAKU_PERSIST_PATH", persistDirectory.toString());
        server.start("makefile-" + target);
    }

    private void assertFailSafePostureIsEnforcedOverMcp() throws Exception {
        JsonNode posture =
                new EvaluatorClient(server.getBaseUrl(), null).status("default").path("posture");
        assertThat(posture.path("mode").asText()).isEqualTo("enforce");
        assertThat(posture.path("no_match").asText()).isEqualTo("deny");
        assertThat(posture.path("on_failure").asText()).isEqualTo("deny");
        assertThat(posture.path("audit_level").asText()).isEqualTo("basic");

        try (RawMcpClient mcp = new RawMcpClient("http://127.0.0.1:" + MakeServerManager.MCP_PORT + "/default/mcp")) {
            mcp.initialize();
            HttpResponse<String> denied = mcp.send(
                    """
                    {"jsonrpc":"2.0","id":"unmatched","method":"tools/call",
                     "params":{"name":"unmatched-tool","arguments":{}}}
                    """);
            assertThat(MAPPER.readTree(denied.body()).path("error").path("code").asInt())
                    .as(denied.body())
                    .isEqualTo(-32003);
        }
    }

    private JsonNode forwards() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(server.getBaseUrl() + WanakuTestConstants.FORWARDS_PATH))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            JsonNode forwards = MAPPER.readTree(response.body()).path("data");
            assertThat(forwards.isArray()).as(response.body()).isTrue();
            return forwards;
        }
    }
}
