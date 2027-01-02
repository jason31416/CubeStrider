# CubeStrider 0.9.0

A rhythm parkour minigame for a dedicated Paper 1.21.8 server with Java 21. The client uses vanilla movement and one resource pack per song.

## Install

1. Run `mvn package`. Put `target/cube-strider-0.9.0.jar` in the server's `plugins/` directory and start Paper. The plugin creates an empty `plugins/CubeStrider/charts/` directory. No songs are bundled or downloaded.
2. Install a trusted [chart](CHART.md) by placing its ZIP or extracted folder directly in `charts/`. Install only one copy per song ID. Run `/cs reload`. A fresh server can also load charts placed there before startup.
3. For remote players set `pack-url` in [config.yml](src/main/resources/config.yml) to the publicly reachable HTTP(S) URL and open the download port (default TCP 8127). The default loopback URL is for local play. Each player needs to accept the music pack and turn up Jukebox / Note Blocks.
4. The first server world is the lobby. Use adventure mode in the lobby, full hunger, all particles and normal movement speed. Starting a run switches the player to Adventure and clears their inventory. Right-click the compass or type `/cs`. Left-click a disc to play or right-click for the leaderboard. Hover over the disc for chart and personal best details. A full hotbar leaves the command available.
5. Move or jump to start. Turning in place keeps the clock stopped. The grey ring fills before departure, cyan cues takeoff, the smallest gold ring marks landing and the lavender diamond previews the following jump. On slime, release jump and sneak.
6. Hold the item in slot 1 to retry or slot 9 to abandon the run. Right-click twice within 1.5 seconds, releasing the button between clicks. Changing slots cancels confirmation. For building notes, the game equips a stack in slot 3 with an Adventure mode placement restriction. Right-click the support face to place a block. The original inventory, selected slot and game mode return on exit, disconnect or orderly shutdown. Use an empty lobby inventory on a dedicated server because this backup lives in memory.

## Autoplay

Shift + left-click a song in the selector or use `/cs auto [id]`. The demo starts automatically in first person after the music pack and course load. Click the chat buttons to switch cameras, choose a checkpoint, replay or exit. Sneak to detach into free flight. Right-click the hotbar controls in flight to replay (1), follow in first person (3), chase from behind (5), choose a checkpoint (7) or leave (9).

Each demo runs in its own lane and appears as AUTO in the watch menu. The animated armor stand wears the host's head. The camera follows the chart guide or a path inferred from notes. Interactions, jumps and judgments follow the song clock. This scripted preview cannot verify physical reachability and never saves a result. Seeking restarts the corresponding audio clip for everyone. Attached viewers follow the runner and free cameras stay where they are.

## Watching a run

Right-click the lobby spyglass or use /cs watch. Click a head with either button to start in free flight behind the runner. In flight, click the runner with either mouse button to follow them. Sneak to detach and resume Survival flight. Slot 1 returns to the runner, 2 attaches the camera, 5 opens the live list, 7 toggles other viewers, 8 changes flight speed and 9 leaves.

A viewer shares the live course, effects and judgments. Free flight stays inside fixed route bounds extended by 32 blocks horizontally and 24 vertically. Viewers keep their position and viewing angle when the runner moves or retries. Sneaking out of first person resumes flight at the camera position. The runner cannot see the viewers. On a mid-song join, music starts at the next existing audio clip or retry. Join before the first move to hear the whole song. Watching never records a score.

## Scoring

The action bar shows the last judgment and a red–yellow–green timing bar with a white position marker. The boss bar tracks song time and shows current score / maximum points available from resolved required targets. A skipped required target becomes MISS when a later target is reached and still counts toward that maximum. First contact resolves each target once. Optional pads carry no points and leave the combo unchanged. The guide's visual timing and chart grace are independent of scoring.

| Absolute error | Judgment | Credit |
| --- | --- | --- |
| 0–100 ms | PERFECT | 100% |
| 101–500 ms | PERFECT | Linear from 100% down to 95% |
| 501–1000 ms | EARLY or LATE | 50% |
| Over 1000 ms or skipped | MISS | 0% |

A full run is worth 1,000,000 points. Each required target has equal weight. Only the final total is rounded. SS starts at 99%, S+ at 96%, S at 93%, A at 90%, B at 80% and C at 70%. Lower scores receive D. A clear without a MISS or a rewind earns FULL COMBO, upgraded to ALL PERFECT if every required target was PERFECT.

A checkpoint commits all judgments through its landing. Falling or retrying discards every later judgment, restores the committed score and maximum combo, and resets the current streak. Falls and manual retries are counted separately and cost no points. Only a fall automatically rewinds. The fall line sits two blocks below the lowest of the last required contact and the next two required pads. A MISS or a pause leaves the player in control.

Chat shows the final breakdown with replay, leaderboard and song select links. The top ten show each player's best finish. Hover a row for judgment counts and run details. Ties use fewer misses, then earlier completion. SQLite stores all finishes in `records.sqlite`.

## Commands and language

Use /cubestrider as an alias for /cs.

| Command | Action |
| --- | --- |
| /cs | Open song selection |
| /cs list | List IDs and songs |
| /cs play [id] | Play default-song or the first available ID in alphabetical order |
| /cs auto [id] | Start an unranked demo |
| /cs view first / chase / free | Choose one Autoplay camera mode |
| /cs seek [number] | Open the checkpoint menu or jump to a checkpoint, starting at 1 |
| /cs top [id] | Show the leaderboard |
| /cs retry | Return to the last checkpoint |
| /cs restart | Reset the run and all counters |
| /cs watch [player] | Browse live runs or join a runner in free flight |
| /cs leave | Stop watching, cancel loading or abandon the run |
| /cs volume [music 0-100] | Show or set music volume for the next start or retry |
| /cs recommend | List recommendations. Requires cubestrider.recommend (OP by default) |
| /cs reload [id] | Reload configuration, languages and one or all songs. Requires cubestrider.reload (OP by default) |

Set `language` to a filename stem from `plugins/CubeStrider/lang/`. The default is zh_CN. The console uses en_US. Edit the [MiniMessage templates](src/main/resources/lang) and use `/cs reload`. Missing keys fall back to bundled translations, then English. Keep placeholder names intact. Values from player names and chart files are inserted as literal text. Song titles, credits, difficulty and hints come directly from chart metadata in every language. Existing games retain their original chart and HUD until exit.

## Recommended songs

Recommended songs fill the first pages of the selector in administrator order, up to 21 per page. Other songs start on a fresh page in ID order. Each song appears once. Click the nether star or heart of the sea at the top to jump between sections.

Operators and anyone with `cubestrider.recommend` can manage the list from the game or console. Changes are saved immediately and appear the next time a player opens the selector.

| Command | Action |
| --- | --- |
| `/cs recommend add <id> [description]` | Append an installed song with an optional note |
| `/cs recommend edit <id> [description]` | Replace the note or omit it to clear it |
| `/cs recommend move <id> <position>` | Move a song to a position starting at 1 |
| `/cs recommend remove <id>` | Remove one recommendation |
| `/cs recommend list` | Show the ordered list, including unavailable songs |
| `/cs recommend clear` | Clear all recommendations |

You can also edit `plugins/CubeStrider/recommendations.yml` and run `/cs reload` to apply the file. Unavailable songs stay in the file and reappear in the selector when installed again.

```yaml
recommendations:
  - id: first_light
    description: "Start here for your first run!"
  - id: monody
```

## Charts and operations

The server reads folders and ZIPs through the same [chart format](CHART.md). Use /cs reload for additions, removals and changed IDs. Use /cs reload ID for one song. Both commands also refresh settings, recommendations and language files. Restart after replacing the plugin JAR.

At startup the plugin logs invalid charts and skips duplicate IDs. During reload an invalid selection, duplicate ID or failed port bind keeps the previous catalog and settings. Active players can finish their runs. Pending downloads for changed charts may need to be requested again.

The dedicated void world cubestrider_sky holds reusable lanes spaced 2048 blocks apart. Its cubestrider-lanes.txt registry ties regions to layout keys. On startup, an arena without a registry is moved to a timestamped backup. Removing a song preserves its slots for later reuse. Dynamic blocks and displays reset independently of static scenery. Lane preparation shares a roughly 5 ms budget per tick and starts at most one player per tick. Chunk loads can exceed that budget. Pack downloads use four workers. The pack-cache directory is rebuildable while the server is stopped.

## Development

Run `mvn test` with Java 21 or later. Tests use synthetic chart data and a mock server. Real music, schematics, chart compilers and full-song simulations belong in a separate chart workspace. The Maven resource list only includes configuration, recommendations, the plugin descriptor and language files.
