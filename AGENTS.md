# Repository navigation

Use [the Graphify report](graphify-out/GRAPH_REPORT.md) for a map of the mobile and TV code. [Graphify memory](graphify-out/memory/) records project decisions and verification limits. Confirm details in the current source, especially when local changes differ from the last graph refresh.

From the repository root, an installed Graphify CLI can query the saved graph and refresh it locally.

```sh
graphify query "SoundReferenceSession TvVolumeClient" --budget 1200
graphify extract . --code-only
graphify cluster-only . --no-label --no-viz
```

The graph covers source symbols. Use the Android manifests and Gradle files for permissions and build settings. Add durable decisions to `graphify-out/memory/` with `graphify save-result`.
