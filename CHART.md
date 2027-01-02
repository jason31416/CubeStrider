# CubeStrider chart format v2

## Installation

Place a chart folder or ZIP directly under `plugins/CubeStrider/charts/`. A ZIP may put `chart.json` at the root or inside one enclosing folder. Store any `map.schem`, referenced Ogg Vorbis clips and `assets/` beside that file. A chart ZIP is server input. Players receive a generated resource pack containing the song audio and client assets.

Use a unique `meta.id` of 1–64 lowercase ASCII letters, digits, hyphens or underscores. The ID survives file renames. Run `/cs reload ID` to pick up edits and re-enter to test. Use `/cs reload` for removals and ID changes. Both an archive and its extracted copy would claim the same ID.

ZIP limits are 4096 entries and 256 MiB expanded per archive. Paths must be relative with forward slashes and no dot segments. The JSON limit is 32 MiB for either source. Use UTF-8. Give each archive entry a distinct name of at most 1024 characters. Use single slashes between components and exclude colons, backslashes and NUL characters. Install only charts you trust.

## Metadata

Keep song information in the `meta` object. Title is required. The menu shows optional artist, mapper and difficulty, with a music disc fallback for an absent or invalid item icon. Express difficulty as numeric text such as `"6"` or `"10.4"`, using the proficiency rating described by the authoring guide. A hint appears when entering the course. These values are plain text across all interface languages. The release string `meta.version` is independent of `formatVersion` and `scoreVersion`. Metadata edits preserve the v2 leaderboard when the song ID stays the same.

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
    "difficulty": "3",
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

## Data dictionary

Save a single JSON object. Times are integer milliseconds measured from the beginning of the decoded recording, including silence. An index counts from zero. A position is an array of three integer block coordinates in X, Y, Z order. A vector is an array of three finite numbers. Use JSON booleans for all flags. The server ignores unrecognized authoring fields.

| Top-level field | Value and default |
| --- | --- |
| `formatVersion` | Set integer `2`. The loader assumes legacy v1 when absent. |
| `meta` | Object of plain strings. Supply `id` and `title`. Optional `artist`, `mapper`, `difficulty` (numeric text), `icon` (item key), `version` and `hint`. |
| `notes` | Required array of at least two targets in strictly increasing `ms` order. |
| `tracks` | Array of `{"ms":0,"audio":"theme.ogg"}`. Defaults to the audio-bearing notes. |
| `bpm` | Positive number. A missing or nonpositive value disables beat countdowns. |
| `duration` | Optional song length in ms including the tail. The normal runner uses a short finish hold when omitted. |
| `offset` | Required minimum block position for `map.schem`. The local schematic cell `[0,0,0]` maps here. |
| `environment` | Optional object with `time` and/or `weather`. Omitted settings inherit the current scene defaults. A time transition here starts at song time zero. |
| `guide` | Optional array of waypoints, generated from targets if empty. |
| `events`, `displays` | Arrays of timed cues, empty by default. The server sorts each by `ms`. Ordering among simultaneous cues follows file order. |
| `scoreVersion` | Optional leaderboard season string, detailed below. |

### Targets

| Note field | Meaning |
| --- | --- |
| `ms` | Required departure time. The first is zero. Use the arrival time for an immediate jump or the final target. |
| `pos`, `radius` | Required position and tolerance in blocks, `0 < radius <= 32`. Regular landings use the horizontal top surface. Glide rings use a circular opening in an oriented plane. |
| `landing` | Arrival time. Supply on every target after the start for arrival scoring. Each must satisfy `previous.ms < landing <= ms`. |
| `checkpoint` | Defaults to true when the note has `audio`, false otherwise. With explicit tracks set this flag separately. The start must be a checkpoint. The finish must be required and have this flag false. |
| `audio` | Optional filename for the implicit track list. Every checkpoint requires an exact track start at its departure time. |
| `yaw`, `pitch` | Respawn orientation in degrees, defaulting to 0 and 23. South is yaw 0, east −90, west 90 and north 180. Positive pitch looks downward. |
| `grace` | Optional integer ms extending guide timing, default zero. |
| `optional` | Defaults to false. Only intermediate targets with `landing` and no save may be optional. |
| `condition` | Optional object with `type`, `pos`, optional `block` and for `enter` an inclusive `to`. A `ring` uses the note's own `pos`. Conditions require arrival timing. |

A guide waypoint contains `ms`, `pos` and optional `jump`, `stop`, `velocity`, `kind`, `section` and `optional`. Use strictly increasing nonnegative times. End with `jump: false`. The defaults for flags are false. A positive velocity specifies initial vertical blocks per tick. Use `0.42` for an ordinary jump. Use strings for annotations. The kinds `rest`, `stop`, `hold` and `wait` also signal a pause. For an interaction in midair, include a separate note for the click and guide the runner directly from takeoff to physical landing.

### Timing example with a save

This fragment uses two clips. Start the second at 2500 ms. The player lands at 600 ms, waits, then leaves the same block at 2500 ms. A restart there begins with that second clip. Place the three pads in the schematic or with timed block events.

~~~json
{
  "bpm": 100,
  "tracks": [{"ms":0,"audio":"a.ogg"},{"ms":2500,"audio":"b.ogg"}],
  "notes": [
    {"ms":0,"pos":[0,0,0],"radius":0.8,"checkpoint":true},
    {"ms":2500,"landing":600,"pos":[3,0,0],"radius":0.8,"checkpoint":true},
    {"ms":3100,"landing":3100,"pos":[6,0,0],"radius":0.8}
  ],
  "guide": [
    {"ms":0,"pos":[0,0,0],"jump":true},
    {"ms":600,"pos":[3,0,0],"stop":true},
    {"ms":2500,"pos":[3,0,0],"jump":true},
    {"ms":3100,"pos":[6,0,0],"jump":false}
  ]
}
~~~

## Coordinates, timing and scoring

Positions are relative block coordinates [x,y,z] with the origin at Y=96. X ranges from -4096 to 4096, Y from -150 to 210 and Z from -500 to 500. The optional map.schem is a gzip-compressed Sponge v2 schematic. Set offset to its minimum corner. Use Version 2, positive Width, Height and Length, a Palette compound mapping block states to integers, and a BlockData byte array of unsigned varint indices in X-fastest, Z-next, Y-last order. The importer reads non-air blocks and block states, skipping entities and block entities.

Use absolute milliseconds throughout. Duration includes the outro. Notes increase in time from zero. The first is a checkpoint, the last is the finish. Specify landing on every note after the start for arrival scoring. ms marks departure. The landing test uses the top face and a square of half-width radius. Omitting all landing times selects legacy takeoff scoring. First contact resolves each required target. Skipping one records a MISS. Optional targets do not affect accuracy, combo or fall height. The default windows are PERFECT through 500 ms of absolute error, EARLY or LATE through 1000 ms, and MISS beyond that. A retry retains results through the last checkpoint and replaces the later attempt.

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

Supply integer ms, pos and one operation. Both events and displays accept optional trigger and on fields. Only scheduled block events accept preview. Only particles and sounds accept space. Use [0,0,0] where a position is irrelevant.

| Operation | Fields |
| --- | --- |
| block | Vanilla block state. Use air to remove it and a separate sound event for break audio. |
| particle | A Bukkit particle requiring no extra data, or minecraft:dust with decimal rgb. Set count to 1–128. Shapes include point, cloud, sphere, ring and vertical line. Set spread in [0,64] and speed in [0,5]. Both default to zero. With both particle and shape omitted the server draws dust with spread 0.32. The default rgb is black. The scene budget is 160 particles per player per tick. Events over 150 ms late are skipped for particles and sounds. |
| sound | A lowercase vanilla key using letters, digits, underscores, dots, colons or hyphens, such as minecraft:block.glass.break or a local file such as bell.ogg. Volume defaults to 1 and allows 0–4. Pitch defaults to 1 and must be positive and at most 2. |
| environment | Set time to 0–23999 or weather to clear or rain. Use optional `duration` and `easing` for a gradual time change. |
| message | Runner-only chat text (1–512 characters). Supports MiniMessage colors, decorations and reset. Use pos [0,0,0] and omit space. |
| action | Player actions listed below. Run-local effects clear on retry or exit. |

A timed message follows the song clock. For example, `{"ms":3600,"pos":[0,0,0],"trigger":4,"on":"contact","message":"<gold>Hold here until the countdown ends."}` appears on contact if note 4 lands at 3600. Immediate contact messages on a checkpoint also appear on respawn there, before movement. Delayed messages and earlier instructions are not replayed on respawn. Use meta.hint for instructions before the first move.

The default space is map, relative to block centers. For player space use [right,up,forward] from eye position with horizontal facing. Note space offsets the trigger pad surface along map axes. Route space uses that surface with the next jump heading or the last heading at the finish. Both note and route require trigger.

| action.type | Fields |
| --- | --- |
| effect | levitation, slow_falling, jump_boost, speed or slowness. Set ticks to 1–600 and amplifier to 0–10. Existing effects of the same type take priority. |
| velocity / boost | Set or add vector [x,y,z]. Each component has magnitude at most 3. |
| teleport | Move to the top of the event block while retaining facing. |
| give / take | Set item to a placeable block name and amount to 1–64. Each material is capped at one vanilla stack. Hotbar slot 3 (inventory index 2) shows the next needed material in stock. New stacks are auto-selected. |

Place extra client assets under assets/namespace/. Use lowercase letters, digits, underscores, dots and hyphens for each path component. Place local sound event Vorbis files beside chart.json. The plugin reserves assets/cubestrider/sounds.json and the sounds folder in that namespace. The pack-cache directory is safe to rebuild offline.

### Sky time transitions

Use `environment.duration` in milliseconds to advance the sky from the current time to `environment.time`. Omit duration or set it to zero for an immediate change. Weather takes effect when the cue fires. A weather-only cue lets the current time transition continue.

~~~json
{"ms":30000,"pos":[0,0,0],"environment":{"time":1000,"duration":8000,"easing":"smooth"}}
~~~

Starting at 18000, this cue moves forward through 23999 and 0 to reach 1000 at 38000 ms. Equal endpoints hold the time steady. Choose `smooth` (default), `linear`, `inOutSine`, `outCubic` or `step`. A new time cue starts from the value reached at that instant. Triggered transitions start at the actual trigger plus its delay. Checkpoint retries and autoplay seeks reconstruct the sky at the checkpoint's song time using authored cue times.

## Interactions and checkpoints

Use condition for interaction targets. The default mode is ordered. Use the main hand. For place_block the clicked face must lead to the exact destination. Give matching blocks before the jump. A successful vanilla placement in the empty target cell consumes one block and resolves the interaction. Use a separate landing note to score the subsequent landing. Use solid supports, allow Survival reach and player clearance, and avoid multi-block placements. Clicks, placement and removal require the player to be within radius of the target pad surface.

~~~json
{"ms": 100, "pos": [0,0,0], "action": {"type":"give", "item":"stone", "amount":1}}
~~~

~~~json
{"ms": 700, "landing": 600, "pos": [0,0,0], "radius": 2, "condition": {"type":"place_block", "pos":[1,0,0], "block":"stone"}}
~~~

Use break_block for left-click removal or interact for right-click activation. Both accept an optional block filter. For enter, pos and to describe an inclusive region checked against the player's feet, including airborne positions. Interaction targets cannot be checkpoints.

For a break_block, place_block or interact between the start and finish, choose a condition.mode.

| mode | When the action is available | Route progress |
| --- | --- | --- |
| ordered (default) | At the current target | Blocks later landings unless optional |
| free | Throughout the current checkpoint segment | Later landings can proceed |
| required | Throughout the current checkpoint segment | Blocks later landings until activated, even on a MISS |

For example, `"condition":{"type":"break_block","pos":[3,1,0],"block":"glass","mode":"free"}` lets a player break the glass before the preceding landing or after the next one. The target must exist and be in reach. For repeated matching cells, a scheduled reappearance separates successive breaks. Otherwise the closest landing time owns the click. Each occurrence activates once. The segment starts when play begins or the preceding checkpoint is reached. It ends on reaching the next checkpoint or finish. Charts using these modes require each checkpoint in sequence.

Score each independent action against landing. An error beyond 1000 ms costs the full value. A missed deadline or closing the segment settles a pending score once. A player can still activate a timed-out action until the segment closes. Only an actual activation sends contact. Only a scored timing inside the window sends hit. Use contact to reveal a platform even after a MISS. Use optional=true for an unscored action that leaves combo intact. In required mode the action still gates progress.

Retries restore blocks, environment and the building stack at the checkpoint time. Ordered required edits are treated as completed. Independent edits and their contact or hit events follow the actual outcomes of the saved segment. Temporary optional edits do not persist across checkpoints. Keep the required path independent of optional actions. Prior impulses, sounds, teleports and effects do not replay. Retrigger necessary effects on checkpoint departure.

## Elytra gliding

Use one or more consecutive `ring` notes between two physical pads. Build both pads and leave the openings clear. The launch pad equips temporary elytra. The player jumps and presses jump again in the air to open them. Set `deploy` on the first ring to `"auto"` for automatic deployment on descent, or omit it for `"manual"`. Vanilla gliding controls speed and direction. Landing on the designated pad ends the flight and restores the chest slot.

~~~json
[
  {"ms":0,"pos":[0,20,0],"radius":1,"checkpoint":true},
  {"ms":1500,"landing":1500,"pos":[14,13,0],"radius":3,"condition":{"type":"ring","deploy":"manual"}},
  {"ms":3000,"landing":3000,"pos":[34,8,4],"radius":3,"condition":{"type":"ring","mode":"free"}},
  {"ms":4500,"landing":4500,"pos":[56,4,5],"radius":3,"condition":{"type":"ring","normal":[1,0,0]}},
  {"ms":6000,"landing":6000,"pos":[76,0,5],"radius":2}
]
~~~

Each ring is an intermediate target with `landing == ms`. Put checkpoints on pads. The center uses the same top-face coordinates as a pad, one block above the base Y of `pos` and centered on X and Z. The forward direction defaults to the vector from the preceding target to the center. Set `normal` to a nonzero [x,y,z] vector to orient the opening explicitly. Only a forward crossing through the disc while gliding counts. The server interpolates the crossing time along the movement segment.

Rings are required in order by default. Crossing a required ring advances the route even on a timing MISS. Landing beyond a missing required ring cannot finish the flight. Set `mode` to `"free"` to allow skipping a ring. Passing a later ring or landing closes skipped free rings with a MISS. Set `optional: true` on the note to exclude it from scoring independently of its route requirement. Use `contact` for any successful crossing and `hit` for crossings inside the scoring window. The regular fall check uses center Y minus radius for each scored ring.

## Displays

Supply pos, block, positive duration in ms and absolute ms. For the simple animation form supply a scale vector. Optional shift and slide are vectors in blocks. Slide uses a smooth translation after delay over travel ms. Both times are nonnegative and zero travel uses the full duration. Without slide, the scale pulses, rise controls height in blocks, and angle and yaw control rotations in degrees. Numeric offsets default to zero. Up to 48 displays may be active. Alternatively define full poses with keyframes. Each pose requires integer t and vectors translate, rotation and scale. The pivot is the block top center. A translation of [0,-0.5,0] centers a unit cube in the target block. The default easing is linear. Increase t strictly from zero through duration. translate uses blocks, rotation uses XYZ degrees and scale uses axis multipliers. The arriving frame selects linear, smooth, outCubic, inOutSine or step easing. Allow roughly two ticks for client interpolation.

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
