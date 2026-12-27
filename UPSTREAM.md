# Upstream

Compare the [official HQ source](https://github.com/mrcharlesiv/hermes-hq-app) across its Android
client, shared web UI and original native gateway implementation. This app keeps its existing package,
saved connections, Direct updater and Play distribution paths.

| Field | Value |
| --- | --- |
| Upstream repo | https://github.com/mrcharlesiv/hermes-hq-app |
| Last synced upstream commit | `26fbe233b240ecd5543610612ec493853b49cbdb` (2026-12-12, iOS 1.0.8) |
| Last upstream review | `6e323a948f4e0298045bf951d4b5b12aaca62833` (scope below, open gaps retained) |
| Specs ported from | `docs/spec/01`, `02`, `03`, `04`, `06`, `1x-questions` |

## Sync procedure

1. Clone or update the upstream repo next to this one (default path `../hermes-hq-app`).
2. Before a release, run `scripts/upstream-diff.sh ../hermes-hq-app --check`. Exit 3 means new commits need review. Exit 0 means no tracked changes since review. Other failures require investigation. Omit `--check` to include the full backlog since the sync anchor. Use an official clone with origin pointing to the repository above.
3. For each change that touches a ported area, update the matching Kotlin (map below) and its unit test.
4. Run `./gradlew testDirectDebugUnitTest testPlayDebugUnitTest assembleDirectDebug` and the fixture tests (README, "Build it yourself" › "End-to-end tests").
5. Record the review head with tested behavior and remaining differences. Advance the full sync anchor only after accounting for all outstanding work through that commit.

Direct, Play and GitHub release scripts call `scripts/review-upstream.sh` before preparing artifacts.
The check is advisory. Set `HQ_UPSTREAM_DIR` to a local official clone to see matching paths.
Without one, the check compares the public main SHA and gives a link to the full range if it changed.
Network errors produce an explicit warning and leave offline builds available.

## Spec → Kotlin map

| Upstream | Android |
| --- | --- |
| `docs/spec/01-transport-auth.md` | `net/` (GatewayAddress, GatewayHttp, SignIn, RpcSocket, GatewayConnection, Accounts) |
| `docs/spec/02-bots-sessions.md` | `model/` (Bot, RosterRules, Head, SessionRow), `ui/ListsScreens.kt`, `ui/HeadView.kt` |
| `docs/spec/03-chat-history.md` | `chat/HistoryFold.kt`, `chat/TranscriptCache.kt` |
| `docs/spec/04-send-stream-stop.md` | `chat/ChatSession.kt`, `chat/ToolWords.kt` |
| `docs/spec/1x-questions.md` | `chat/RequestCenter.kt`, the question docks in `ui/ChatScreen.kt` |
| `docs/spec/1x-attachments.md`, `HermesKit/Attachments/` | `chat/attachments/`, `ui/attachments/`, `GatewayHttp.upload`/`download` |
| `docs/spec/06-native-feel-and-design.md` | `ui/Theme.kt`, `ui/Markdown.kt` |

Where a spec table and upstream's own unit tests disagree, the tests win: they are run on every upstream build.
(Example: the `ivy` and `otto` rows of the head-vector table in spec 02 §10.3 are stale; `HeadTest` uses
`Tests/HeadModelTests.swift`.)

## Partial HQ 2 review, 2026-12-26

The sync anchor above remains unchanged. This review covers selected behavior through
`5543d436b51a338e34e29acef315b5abca7bef3e` (iPhone and iPad 1763). The comparison used
`scripts/upstream-diff.sh ../apple` and the upstream log, including HQ 2 changes outside the script's path filter.
The 178 commits include release notes, platform packaging and changes to the separate upstream Android client.

| Area | Android outcome |
| --- | --- |
| Project membership | Ported the vectors from [#1500](https://github.com/mrcharlesiv/hermes-hq-app/pull/1500), exported as #1489 at `c6061ed0f3e52c101a5810efe1c89b50dc2bcb11`. Explicit assignment wins, then tree membership, then legacy path inference. Unknown explicit IDs keep their profile key. Membership moves patch `project_membership`. New chats send `project_id`. Path-only trees keep folder keys and workspace moves. |
| Working and reads | The same export supplies the Activity and ReadSync vectors. The list excludes queued admissions and terminal helper tasks. Prompt admission, busy retries and submission IDs remain separate. Successful empty polls clear work, failed reads preserve the previous result, and stale replies are filtered before caching. An explicit unread dot can coexist with the Working ring. |
| Commands | Ported composer queue handling from `24af95d2` and queue controls from `755b45cf`. Authority compression follows `27d8259b` with an owner, revision, generation and replay receipt. Plain gateways retain `session.compress`. |
| Chat edits and navigation | Branch and rename reuse authority receipts. Steering checks the socket and execution generation. Resume, switch and sessions use the bot chat picker. Save uses gateway export and the Android document picker. Alt+Enter uses the existing list continuation logic. |
| Inbox and scheduled messages | Adapted the Inbox from `2a2ca2e6` to More and Jobs. Alerts use an opt-in per bot and require a connected background watcher. Following `e65e5750`, check recent history for quiet reports on the active account. Limit checks to three chats per refresh and retain uncertain or manually marked unread state. |
| Hermes 1.1.1 | Upstream `70a708b9` updates the generated contract and documentation. The login ID moved to a header. Android SignIn uses cookies and verifies `/api/auth/me`. Nullable helper start times are accepted by ActivityModels. No changes to authentication or browser access. No real 1.1.1 gateway was used. |
| Existing behavior | GatewayIsolationTest exercises colliding chat IDs and separate sign-ins. ChatActivityLifecycleTest covers delayed history and warm and cold recovery. SharedQuestionsTest and ApprovalQueueTest cover questions, pending approvals and dismissal by another client. Transcript already marks unconfirmed delivery and ActionHost copies plain text. |
| Platform scope | Apple lock-screen playback, iPad pane layouts, Mac sidebar and desktop packaging have different platform integrations. This pass does not change them. |

### Remaining verification and differences

- Exercise membership writes and new chats on a membership-capable gateway. The public Sessions fixture models the legacy folder API. An explicit assignment that is refused fails visibly instead of silently creating an unassigned chat.
- Check real two-device notification timing and a live authority compression/reconnect. Automated coverage uses scripted responses, synthetic events and loopback fixtures.
- Verify the Android document picker write, connected Inbox alerts, and generation-pinned steering on supported devices and gateways. Complete task, voice and tile equivalence has not been established.

## Android and shared web review, 2026-12-27

Compared our GitHub `v0.4.29` release against [official source at 6e323a94](https://github.com/mrcharlesiv/hermes-hq-app/tree/6e323a948f4e0298045bf951d4b5b12aaca62833/v2).
Use the release tag as the baseline when the default branch trails a release. The official Gradle project
defaults to `com.hqbot.android`, API 26+, version `2.0.0-dev`. Our Direct and Play builds use
`net.sitekings.hermeshq`, API 28+. These are separate installs. Keep our package and signing identity for upgrades.

| Official change | Port and evidence | Difference to track |
| --- | --- | --- |
| Android import `3178992e` | Compare the [42 workflow areas](https://github.com/mrcharlesiv/hermes-hq-app/blob/6e323a948f4e0298045bf951d4b5b12aaca62833/v2/android/WORKFLOWS.md) by behavior. Our app already has saved gateways, Sessions, Jobs, Projects, Tasks, message actions, voice and tiles. | No claim that all workflow scenarios pass. OpenClaw connections and the official Firebase flavor are outside this Hermes port. |
| Android `e04c3e6d`, web `3fe57dda` | `HistoryFold`, `ChatSession`, `DeliveryReviewTest`. Preserve uncertain sends on normal history refresh. Use a visible user row with a positive row ID and matching input or submission identity, including a joined queue. | The transcript cache is bounded. A gateway without IDs cannot confirm by text. We do not implement the official persistent receipt review screen. |
| Android `e65e5750`, web `682985d8` | Already in 0.4.29. See `UnreadStoreTest` for quiet scheduled reports, question handling and stale reads. | At most three active-account checks per roster refresh. |
| Android `e27ff0d5` and the shared gateway adapter | `ChangeEventsTest` exercises two clients, push add-on and legacy task changes, reconnect and irrelevant events. | Refreshes the open list. Background reminder scheduling is separate. |
| Android `f5a9dda0`, `dfc2913e`, `bb6b48e5` | `UsageLimitsTest` and `FavoritesTest` cover missing readings, expiry, login scope, Nous Portal, OpenRouter and Token Usage labels. | Uses existing Hermes billing and usage surfaces. Separate `session.account_usage`, `usage.bars` and OpenClaw paths remain unverified. |
| Shared web `de77dfbc` | `PromptSuggestionTest`, `ComposerParityTest` and settings tests cover the optional gateway hint. A matching completed turn can suggest editable text in an empty composer. | Requires `prompt.suggestion` from Hermes. No local text prediction. |

Keep reviewing Android and web changes independently. Examples still requiring comparison include project
preference migration from folder keys, foreground manual unread marks during execution, project unread
counts and navigation, tablet layout, theme-aware tiles, and voice continuity. Platform packaging changes
such as Intel Mac updates do not change the Android updater.

### Verification for this review

- Official Android debug assembled. 66 selected upstream tests passed across delivery, Bot previews,
  Tasks and usage. The Android 16 emulator opened the sample workspace and More → Tasks.
- The port passed 1,617 tests in each flavor, with 40 skipped per flavor. Six opt-in Direct fixtures
  passed separately, covering questions, attachments, Sessions, Working and unread, menu commands,
  and Tasks including a stale revision. Android 16 opened Projects and Inbox in the demo.
- Synthetic events exercised cross-client task changes and suggestion acceptance. No production
  accounts, live suggestion provider, physical tablet or web browser tests were used.
