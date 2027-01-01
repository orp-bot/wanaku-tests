# Integration test modules

Each Maven module of this repository tests one area of Wanaku. All modules need the `wanaku-server` binary
(`wanaku.test.server.binary`). This page lists what else each module needs and what it covers.

## Modules

| Module | Covers | Also needs |
|--------|--------|------------|
| `router-tests` | Namespaces, forwards (including static forwards and the registry state across a restart), prompts, enable and disable of entries, evaluator revisions, MCP error responses, server info, and the CLI for namespaces, forwards, evaluators and skill installation. Also the development targets of the Wanaku `Makefile` | [Test MCP server](../fixtures/test-mcp-server.md); the `wanaku` CLI for the `*CliITCase` classes; see [Makefile tests](#makefile-tests) for the `Makefile*ITCase` classes |
| `mcp-forwarding-tests` | MCP forwarding to an upstream MCP server, upstream errors, and header forwarding | [Test MCP server](../fixtures/test-mcp-server.md). The module sets `wanaku.test.server.forward-headers=Authorization`. |
| `resources-tests` | Resources and resource templates through MCP | [Test MCP server](../fixtures/test-mcp-server.md) |
| `governance-tests` | Action policies, LLM and OPA evaluators, posture modes, startup validation and the audit trail | See [Governance tests](governance.md) |
| `camel-integration-capability-tests` | Camel Integration Capability tools in the default and a custom namespace, and through the CLI | See [CIC tests](camel-integration-capability.md) |
| `semantic-router-tests` | Semantic routing through Wanaku, audit delivery, and the `wanaku cloud run semantic` CLI | See [Semantic router tests](semantic-router.md) |
| `a2a-tests` | The managed A2A JSON-RPC proxy | See [A2A proxy tests](a2a.md) |

`test-common` is the shared framework. It has no tests of its own that need a server. See
[Test framework](framework.md).

## Makefile tests

The `Makefile*ITCase` classes of `router-tests` run `make` with the `Makefile` of the Wanaku checkout that contains the
server binary. They skip when that `Makefile` does not have the development targets of
[wanaku-ai/wanaku#2461](https://github.com/wanaku-ai/wanaku/pull/2461). They need these items:

- `make`.
- `cargo`, `cargo-component` and the `wasm32-wasip1` Rust target, for the WASM build and the server tests.
- A debug build of the server (`target/debug/wanaku-server`) and free ports 8081, 8083 and 8084, for
  `MakefileServerITCase`. The `run-dev` and `run-minimal` targets use the default ports of the server.

`MakefileServerITCase` runs `make run-dev` in the checkout, so it can update the modules in `actions/dist/`.
`MakefileTargetsITCase` uses a copy of the sources.

## Test classes

The test classes end in `ITCase`, so the Maven failsafe plugin runs them in the `verify` phase. To find the classes
of a module, run:

```bash
find router-tests -name '*ITCase.java'
```

To run one class, see [Run the tests](run-locally.md#run-the-tests).

## Next steps

- [Run the integration tests on your machine](run-locally.md)
- [Test framework](framework.md)
- [Fixtures and mocks](../fixtures/index.md)
