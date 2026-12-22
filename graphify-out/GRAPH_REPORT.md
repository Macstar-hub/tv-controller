# Graph Report - tv-controller  (2026-12-19)

## Corpus Check
- cluster-only mode — file stats not available

## Summary
- 704 nodes · 1626 edges · 34 communities (14 shown, 20 thin omitted)
- Extraction: 98% EXTRACTED · 2% INFERRED · 0% AMBIGUOUS · INFERRED: 39 edges (avg confidence: 0.85)
- Token cost: 0 input · 0 output

## Community Hubs (Navigation)
- Community 0
- Community 1
- Community 2
- Community 3
- Community 4
- Community 5
- Community 6
- Community 7
- Community 8
- Community 9
- Community 10
- Community 11
- Community 12
- Community 13
- Community 14
- Community 15
- Community 16
- Community 17
- Community 18
- Community 19
- Community 20
- Community 21
- Community 22
- Community 24

## God Nodes (most connected - your core abstractions)
1. `MainActivity` - 49 edges
2. `SoundSettingsSession` - 33 edges
3. `BluetoothDpad` - 31 edges
4. `SoundReferenceSession` - 29 edges
5. `AdaptiveVolumeControllerTest` - 23 edges
6. `AdaptiveVolumeController` - 22 edges
7. `BluetoothRemoteSession` - 19 edges
8. `TvPointerService` - 17 edges
9. `TvConnection` - 15 edges
10. `SoundReferenceActivity` - 14 edges

## Surprising Connections (you probably didn't know these)
- `SoundReferenceSession` --calls--> `SoundReferenceMic`  [INFERRED]
  mobile/src/main/java/com/example/gplusmobile/SoundReferenceSession.kt → mobile/src/main/java/com/example/gplusmobile/SoundReferenceInputs.kt
- `SoundReferenceSession` --calls--> `TvSoundReferenceSource`  [INFERRED]
  mobile/src/main/java/com/example/gplusmobile/SoundReferenceSession.kt → mobile/src/main/java/com/example/gplusmobile/SoundReferenceInputs.kt
- `ControllerApplication` --calls--> `SoundDiagnosticsLog`  [INFERRED]
  mobile/src/main/java/com/example/gplusmobile/ControllerApplication.kt → mobile/src/main/java/com/example/gplusmobile/SoundDiagnosticsLog.kt
- `SoundSettingsSession` --calls--> `AdaptiveServiceLifecycle`  [INFERRED]
  mobile/src/main/java/com/example/gplusmobile/SoundSettingsSession.kt → mobile/src/main/java/com/example/gplusmobile/AdaptiveServiceLifecycle.kt
- `ControllerApplication` --calls--> `SoundSettingsSession`  [INFERRED]
  mobile/src/main/java/com/example/gplusmobile/ControllerApplication.kt → mobile/src/main/java/com/example/gplusmobile/SoundSettingsSession.kt

## Import Cycles
- None detected.

## Communities (34 total, 20 thin omitted)

### Community 0 - "Community 0"
Cohesion: 0.08
Nodes (17): TvVolume, EchoEstimate, ReferenceClock, ReferenceEchoCanceller, ReferenceLevel, ReferenceResampler, ReferenceTimeline, ReferenceWindow (+9 more)

### Community 1 - "Community 1"
Cohesion: 0.06
Nodes (5): BluetoothRemoteService, VolumeReply, PlaybackCaptureService, Callback, TvBridgeService

### Community 2 - "Community 2"
Cohesion: 0.09
Nodes (3): BluetoothDpad, BluetoothRemoteSession, ControllerApplication

### Community 3 - "Community 3"
Cohesion: 0.09
Nodes (3): LanMousePad, Session, MainActivity

### Community 4 - "Community 4"
Cohesion: 0.10
Nodes (9): AdaptiveVolumeConfig, AdaptiveVolumeController, SoundMode, ADAPTIVE, MANUAL, QUIET, VolumeDecision, SoundSettingsSession (+1 more)

### Community 5 - "Community 5"
Cohesion: 0.08
Nodes (12): DpadKey, DOWN, LEFT, OK, RIGHT, UP, DpadReports, Press (+4 more)

### Community 7 - "Community 7"
Cohesion: 0.21
Nodes (3): AudioMeasurementProcessor, AdaptiveVolumeControllerTest, Rig

### Community 8 - "Community 8"
Cohesion: 0.08
Nodes (18): LanServer, NavigationAction, BACK, DOWN, HOME, LEFT, OK, RIGHT (+10 more)

### Community 10 - "Community 10"
Cohesion: 0.12
Nodes (5): AudioMonitor, ReferenceBatch, ReferencePcm, SoundReferenceMic, TvSoundReferenceSource

### Community 11 - "Community 11"
Cohesion: 0.16
Nodes (3): RemoteKeyReport, RemoteKeyTestActivity, CountDownTimer

### Community 15 - "Community 15"
Cohesion: 0.18
Nodes (7): PlaybackProbe, PlaybackSnapshot, PlaybackStatus, CAPTURING, ERROR, IDLE, REQUESTING

### Community 19 - "Community 19"
Cohesion: 0.33
Nodes (5): PlaybackProbePanel, Command, START, STATUS, STOP

### Community 20 - "Community 20"
Cohesion: 0.25
Nodes (3): PlaybackAudioAnalyzer, PlaybackAudioLevel, PlaybackAudioAnalyzerTest

### Community 21 - "Community 21"
Cohesion: 0.36
Nodes (3): TvVolumeClient, VolumeRequestException, VolumeResponse

## Knowledge Gaps
- **29 isolated node(s):** `CAPTURING`, `ERROR`, `IDLE`, `REQUESTING`, `START` (+24 more)
  These have ≤1 connection - possible missing edges. (Counts symbols only; 119 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **20 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `SoundSettingsSession` connect `Community 4` to `Community 16`, `Community 17`, `Community 2`, `Community 10`?**
  _High betweenness centrality (0.185) - this node is a cross-community bridge._
- **Are the 2 inferred relationships involving `MainActivity` (e.g. with `GyroPointer` and `LanMousePad`) actually correct?**
  _`MainActivity` has 2 INFERRED edges - model-reasoned connections that need verification._
- **What connects `CAPTURING`, `ERROR`, `IDLE` to the rest of the system?**
  _29 weakly-connected nodes found - possible missing edges._
- **Should `Community 0` be split into smaller, more focused modules?**
  _Cohesion score 0.07598371777476255 - nodes in this community are weakly interconnected._
- **Why does `MainActivity` connect `Community 3` to `Community 2`, `Community 4`, `Community 5`, `Community 9`, `Community 19`?**
  _High betweenness centrality (0.163) - this node is a cross-community bridge._
- **Are the 4 inferred relationships involving `SoundSettingsSession` (e.g. with `ControllerApplication` and `AdaptiveServiceLifecycle`) actually correct?**
  _`SoundSettingsSession` has 4 INFERRED edges - model-reasoned connections that need verification._
- **Should `Community 1` be split into smaller, more focused modules?**
  _Cohesion score 0.06019871420222092 - nodes in this community are weakly interconnected._