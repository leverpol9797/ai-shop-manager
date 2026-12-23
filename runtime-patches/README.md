# Runtime patches (third_party/kmp-agent-runtime @ 273c816)

These patches are applied by CI after cloning the pinned runtime (`.github/workflows/android.yml`).
Do not hand-edit `third_party/kmp-agent-runtime` in place; keep fixes here so CI and local builds stay reproducible.

## 0001-image-input.patch

**Problem.** The pinned runtime drops user image parts: `TurnAdmission.extractInputText` keeps only `InputPart.Text`, `KernelEvent.TurnStarted`/`TurnCommand.Start` carry no images, and `SessionProjector` rebuilds the user `ModelMessage` as text only. The wire layer already serializes `ModelMessage.images` as OpenAI `image_url` data URLs.

**Fix (minimal, OpenAI-compatible path).** Persist image parts as content-addressed session-store blobs (`PendingObject.Inline`, keyed by sha256) and record their `SessionAttachmentRef` list on `TurnStarted` (encoded/decoded in `SessionEventCodec`). The admission digest mixes image sha256+mime so idempotent replays compare the full input. The projector resolves the blobs via `SessionDirectory.project` and maps them into `SessionItem.UserMessage` parts and `ModelMessage(role="user", images=...)`. No `ModelClient`/wire API changes.

**Touched (line anchors at 273c816).** `SessionEventCodec.kt` (TurnStarted + image ref encode/decode, ~L72/L174/L291), `TurnAdmission.kt` (extractInputImages + digest + inspect, ~L47/L54/L76), `TurnState.kt`/`TurnStateMachine.kt` (Start carries images, ~L97/L53), `TurnEngine.kt` (publish image blobs in start commit, ~L147/L302/L364), `TurnQueueCoordinator.kt` (fail-before-start TurnStarted carries refs, ~L238), `SessionProjector.kt` + `SessionDirectory.kt` (resolve blobs -> `ModelMessage.images`, ~L95/L214/L280).

**Upgrade.** When bumping `RUNTIME_SHA`, rebase/regenerate this patch against the new commit: copy the fresh runtime to a temp git repo, apply with `git apply -3`, fix conflicts, then `git diff <base> > runtime-patches/0001-image-input.patch` and `git apply --check` it against a clean copy. If upstream gains native image-input support, delete this patch and the CI apply step.
