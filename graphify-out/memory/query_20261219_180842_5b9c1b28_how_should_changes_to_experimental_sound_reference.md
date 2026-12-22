---
type: "query"
date: "2026-12-19T18:08:42.797855+00:00"
question: "How should changes to experimental Sound Reference affect the original Adaptive Volume?"
contributor: "graphify"
outcome: "useful"
source_nodes: ["SoundReferenceActivity", "SoundReferenceSession", "ReferenceEchoCanceller", "AdaptiveVolumeController", "TvVolumeClient", "PlaybackReferenceBuffer"]
---

# Q: How should changes to experimental Sound Reference affect the original Adaptive Volume?

## Answer

The original Adaptive Volume is the default and has its own controller, microphone pipeline, foreground service, settings, and state. SoundReferenceActivity and SoundReferenceSession are a separate diagnostics mode. The experiment may use TvVolumeClient for readback and the opt-in LAN PlaybackReferenceBuffer for digital TV PCM. It only computes proposed volume steps. Reference silence, missing samples, poor synchronization, or weak confidence suspend suggestions. Use the PCM captured by TV Agent as the digital reference. Synthetic DSP tests and the local route test passed. Echo cancellation on the physical phone and TV remains to be validated.

## Outcome

- Signal: useful

## Source Nodes

- SoundReferenceActivity
- SoundReferenceSession
- ReferenceEchoCanceller
- AdaptiveVolumeController
- TvVolumeClient
- PlaybackReferenceBuffer