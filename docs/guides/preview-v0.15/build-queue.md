# Build All and Build Queue

**Vita Native v0.15.0 · Android**

> **Archived walkthrough.** These controls and screenshots belong to the earlier v0.15.0 test build on a Retroid Pocket 6. For the v0.15.29 preview, see [Review and queue a build](../first-build.md#review-and-queue-the-build).

Use **Build All** when you already have several games ready for build review. Use **Build Queue** any time you just want to see what's building.

## 1. Open Navigation

Tap the **rightmost icon** in the library toolbar. The Navigation menu contains both **Build All** and **Build Queue**.

![Arrow to the rightmost Navigation icon and box around Build All and Build Queue.](assets/queue-01-navigation.svg)

## 2. Review the batch before starting

Tap **Build All** to check available games across your library, not just the current filter. Review the number of games and any that need attention. Already-built games, games already waiting or active, updates, and patches aren't added to this batch.

Tap **Queue builds** to confirm, or **Cancel** if you're only checking. Games build one at a time, respecting any charging or schedule rules you've enabled.

![Build All review with the game count and Queue builds confirmation highlighted.](assets/queue-02-review.svg)

## 3. Follow the queue

The confirmation opens **Build Queue** automatically. You can close and reopen it from Navigation without stopping work.

- **In progress** shows the current game and its build stage. Use the available pause or cancel controls if needed.
- **Queued** shows jobs in order. Tap a waiting game to move it next, send it to the end, or remove it.
- **Recent results** shows completed, failed, or removed jobs. If a build failed, open that title's Build setup for its specific error.

![An empty live queue with the In progress, Queued, and Recent results sections marked.](assets/queue-03-sections.svg)

If a build waits for power or the scheduled start window, the queue shows the reason. After the app process stops, the interrupted-build review can show what had been waiting or running. It does not restart those jobs automatically.
