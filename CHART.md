# CubeStrider chart format v2

## Installation

Place a chart folder or ZIP directly under `plugins/CubeStrider/charts/`. A ZIP may put `chart.json` at the root or inside one enclosing folder. Store any `map.schem`, referenced Ogg Vorbis clips and `assets/` beside that file. A chart ZIP is server input. Players receive a generated resource pack containing the song audio and client assets.

Use a unique `meta.id` of 1–64 lowercase ASCII letters, digits, hyphens or underscores. The ID survives file renames. Run `/cs reload ID` to pick up edits and re-enter to test. Use `/cs reload` for removals and ID changes. Both an archive and its extracted copy would claim the same ID.

ZIP limits are 4096 entries and 256 MiB expanded per archive. Paths must be relative with forward slashes and no dot segments. The JSON limit is 32 MiB for either source. Use UTF-8. Install only charts you trust.

## Metadata

Keep song information in the `meta` object. Title is required. The menu shows optional artist, mapper and difficulty, with a music disc fallback for an absent or invalid item icon. A hint appears when entering the course. These values are plain text across all interface languages. The release string `meta.version` is independent of `formatVersion` and `scoreVersion`. Metadata edits preserve the v2 leaderboard when the song ID stays the same.

For older flat files without `meta`, the loader reads the corresponding top-level fields. Missing IDs default to the directory name or ZIP filename without its extension.

## Minimal chart

Save this as chart.json beside a Vorbis file named theme.ogg of at least 1.3 seconds. Events supply every block in this example.

~~~json
{
  "formatVersion": 2,
  "meta": {
    "id": "three_steps",
    "title": "Three Steps",
    "artist": "Demo",
    "mapper": "Demo",
    "difficulty": "Normal",
    "icon": "music_disc_cat",
    "version": "1.0.0",
    "hint": "Jump from the gold block."
  },
  "bpm": 100,
  "environment": {"time": 18000, "weather": "clear"},
  "tracks": [{"ms": 0, "audio": "theme.ogg"}],
  "notes": [
    {"ms": 0, "pos": [0,0,0], "radius": 0.8, "checkpoint": true, "yaw": -90, "pitch": 23},
    {"ms": 600, "landing": 600, "pos": [3,0,0], "radius": 0.8},
    {"ms": 1200, "landing": 1200, "pos": [7,0,0], "radius": 0.8}
  ],
  "events": [
    {"ms": 0, "pos": [0,0,0], "block": "gold_block"},
    {"ms": 0, "pos": [3,0,0], "block": "white_concrete"},
    {"ms": 0, "pos": [7,0,0], "block": "emerald_block"},
    {"ms": 600, "trigger": 1, "on": "contact", "pos": [-4,1,14], "space": "player", "particle": "minecraft:firework", "shape": "sphere", "count": 40, "speed": 0.27}
  ]
}
~~~

## Coordinates, timing and scoring

Positions are relative block coordinates [x,y,z] with the origin at Y=96. X ranges from -4096 to 4096, Y from -150 to 210 and Z from -500 to 500. The optional map.schem is a gzip-compressed Sponge v2 schematic. Set offset to its minimum corner. The importer reads non-air blocks and block states, skipping entities and block entities.

Use absolute milliseconds throughout. Duration includes the outro. Notes increase in time from zero. The first is a checkpoint, the last is the finish. Specify landing on every note after the start for arrival scoring. ms marks departure. The landing test uses the top face and a square of half-width radius. Omitting all landing times selects legacy takeoff scoring. First contact resolves each required target. Skipping one records a MISS. Optional targets do not affect accuracy, combo or fall height. See [scoring](README.md#scoring).

The visual guide can supply waypoints ordered by ms. Use jump=true on a departure, velocity for a custom vertical launch, repeated positions for holds and stop=true for beat countdowns based on bpm. The plugin derives basic jumps from notes if the guide is absent. Guide targets pair by arrival time. The gold cue uses a 250 ms radius, extended by grace and capped on the late side of required targets at 1000 ms. This affects the ring only.

Specify audio on checkpoints or supply an explicit tracks array. Explicit tracks take precedence and must increase in time. Every checkpoint needs a track at its exact ms. Additional tracks may start elsewhere. Reusing an audio file is allowed. Use lowercase letters, digits, underscores and hyphens plus the .ogg extension. Bake fades and overlaps into the clips.

## Triggers

Events and displays run on the song clock unless trigger references a zero-based note index. Each signal fires once per target per attempt.

| on | Trigger | Reference |
| --- | --- | --- |
| contact (default) | First physical contact, including a MISS | landing |
| hit | PERFECT, EARLY or LATE | landing |
| jump | Actual departure from the pad | ms |

An event at 3250 with a reference of 3000 fires 250 ms after actual contact. Event delays must be nonnegative. Displays may appear early and hold their initial pose until triggered. Early displays expire on the original timeline. Omit preview for fixed-time placement. A block event with preview set to a note index may appear early when the player gets within two targets.

## Scene events

Supply ms, pos and one operation. Use [0,0,0] where a position is irrelevant.

| Operation | Fields |
| --- | --- |
| block | Vanilla block state. Use air to remove it and a separate sound event for break audio. |
| particle | A Bukkit particle requiring no extra data, or minecraft:dust with decimal rgb. Set count to 1–128. Shapes include point, cloud, sphere, ring and vertical line. Use spread and speed for size and motion. The scene budget is 160 particles per player per tick. Events over 150 ms late are skipped for particles and sounds. |
| sound | A vanilla key such as minecraft:block.glass.break or a local file such as bell.ogg. Volume defaults to 1 and allows 0–4. Pitch defaults to 1 and must be positive and at most 2. |
| environment | Set time to 0–23999 or weather to clear or rain. Either or both can change throughout a song. |
| message | Runner-only chat text (1–512 characters). Supports MiniMessage colors, decorations and reset. Use pos [0,0,0] and omit space. |
| action | Player actions listed below. Run-local effects clear on retry or exit. |

A timed message follows the song clock. For example, `{"ms":3600,"pos":[0,0,0],"trigger":4,"on":"contact","message":"<gold>Hold here until the countdown ends."}` appears on contact if note 4 lands at 3600. Immediate contact messages on a checkpoint also appear on respawn there, before movement. Delayed messages and earlier instructions are not replayed on respawn. Use meta.hint for instructions before the first move.

The default space is map, relative to block centers. For player space use [right,up,forward] from eye position with horizontal facing. Note space offsets the trigger pad surface along map axes. Route space uses that surface with the next jump heading or the last heading at the finish. Both note and route require trigger.

| action.type | Fields |
| --- | --- |
| effect | levitation, slow_falling, jump_boost, speed or slowness. Set ticks to 1–600 and amplifier to 0–10. Existing effects of the same type take priority. |
| velocity / boost | Set or add vector [x,y,z]. Each component has magnitude at most 3. |
| teleport | Move to the top of the event block while retaining facing. |
| give / take | Set item to a placeable block name and amount to 1–64. Each material is capped at one vanilla stack. Slot 2 shows the next needed material in stock. New stacks are auto-selected. |

Place extra assets under assets/namespace/. The plugin reserves assets/cubestrider/sounds.json and the sounds folder in that namespace. The pack-cache directory is safe to rebuild offline.

## Interactions and checkpoints

Use condition for interaction targets. Required interactions must be completed in order. Use the main hand. For place_block the clicked face must lead to the exact destination. Give matching blocks before the jump. A successful vanilla placement in the empty target cell consumes one block and resolves the interaction. Use a separate landing note to score the subsequent landing. Use solid supports, allow Survival reach and player clearance, and avoid multi-block placements. Clicks, placement and removal require the player to be within radius of the target pad surface.

~~~json
{"ms": 100, "pos": [0,0,0], "action": {"type":"give", "item":"stone", "amount":1}}
~~~

~~~json
{"ms": 700, "landing": 600, "pos": [0,0,0], "radius": 2, "condition": {"type":"place_block", "pos":[1,0,0], "block":"stone"}}
~~~

Use break_block for left-click removal or interact for right-click activation. Both accept an optional block filter. For enter, pos and to describe an inclusive region checked against the player's feet, including airborne positions. Interaction targets cannot be checkpoints.

Retries restore blocks, environment and the building stack at the checkpoint time. Required edits are treated as completed. Temporary optional edits do not persist across checkpoints. Keep the required path independent of optional actions. Prior impulses, sounds, teleports and effects do not replay. Retrigger necessary effects on checkpoint departure.

## Displays

Use pos, block, scale, duration and ms. Legacy displays support rise, angle, yaw, shift, slide, delay and travel. Up to 48 displays may be active. Alternatively define full poses with keyframes. Increase t strictly from zero through duration. translate uses blocks, rotation uses XYZ degrees and scale uses axis multipliers. The arriving frame selects linear, smooth, outCubic, inOutSine or step easing. Allow roughly two ticks for client interpolation.

~~~json
{
  "ms": 100, "pos": [3,0,0], "block": "quartz_block", "duration": 480,
  "keyframes": [
    {"t": 0, "translate": [0,-4,0], "rotation": [90,0,0], "scale": [0.2,0.2,0.2]},
    {"t": 350, "translate": [0,0.15,0], "rotation": [-8,0,0], "scale": [1.05,1.05,1.05], "easing": "outCubic"},
    {"t": 480, "translate": [0,0,0], "rotation": [0,0,0], "scale": [1,1,1], "easing": "inOutSine"}
  ]
}
~~~

## Versioning

Layout keys cover the schematic, offset and dynamic block sites. Default score keys also cover notes, block events and actions. Cosmetics, hints, audio, environment, guide paths and global settings do not start a new leaderboard. Use scoreVersion for an explicit season with up to 64 letters, digits and underscores. Update it when gameplay changes.

Omitting formatVersion selects v1. The loader converts legacy fireworks, glass audio and levitation.
