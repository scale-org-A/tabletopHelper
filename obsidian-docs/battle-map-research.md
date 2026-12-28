# Battle Map Research: VTT prior art, rendering, sync, grid geometry, 5e (2014) grid rules, images

Researched 2026-12-07. No code was written and the repository was not modified. The only repo read was
`frontend/package.json` (react ^19.2.7, @tanstack/react-query ^5.104.5, @stomp/stompjs ^7.3.0, sockjs-client ^1.6.1, vite ^8.1.1).

**Status:** the decisions are recorded in [[decisions-log#D246]] and the build plan in [[feature-roadmap#Milestone 27: Battle Map]]. The open questions in section 11 were answered there; this file keeps the evidence and sources behind them.

**Evidence labels**
- **[SRC]**: read on the cited page or source file during the research.
- **[SECONDARY]**: from a search-engine summary, a forum post, or a third-party page. The primary text was not read.
- **[INFERRED]**: my own reasoning or arithmetic from [SRC] facts. Not stated by any source.
- **[UNVERIFIED]**: I could not confirm it. Do not build on it without checking.

---

## 1. Owlbear Rodeo

### 1a. v1 ("Legacy"), repo `owlbear-rodeo/owlbear-rodeo-legacy`
The `owlbear-rodeo/owlbear-rodeo` URL in the brief returns 404. The v1 source is at https://github.com/owlbear-rodeo/owlbear-rodeo-legacy.

- **Licence: personal and non-commercial use only. Modification and redistribution are prohibited, and pull requests are disabled.** We can learn from it but **must not copy code**. [SRC] https://github.com/owlbear-rodeo/owlbear-rodeo-legacy
- **Stack** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/package.json
  - Rendering and state: `konva 8.3.5`, `react-konva ^17.0.2-6`, `@react-spring/konva`, `use-image`, React 17.
  - Networking: `socket.io-client ^4.5.4` with `socket.io-msgpack-parser`, plus `simple-peer` (WebRTC).
  - Supporting libraries: `dexie` (IndexedDB), `deep-diff`, `comlink` (web workers), `polygon-clipping`, `react-use-gesture` (pinch and drag).
- **Lessons the authors list in the README** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/README.md
  - React contexts for state were "a bad idea" for performance. They recommend Zustand, which v2 uses.
  - v1 had no handling of concurrent edits, so delete, edit and undo combinations could corrupt a map. They recommend a conflict-resistant structure (a CRDT), which v2 uses.
  - Images were stored client-side in IndexedDB, and browsers evicted the data (Safari after about a week unvisited). Users lost maps. The authors regret not having cloud storage.
  - Peer-to-peer WebRTC image transfer "will never be reliable" because VPNs, antivirus software and ISPs block it, and TURN relays erase the cost savings.
- **Token sync (v1)** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/src/components/konva/Token.tsx
  - On `dragmove`, the code mutates Konva nodes directly (snapping and attached tokens) and does **not** update React or network state.
  - On `dragend`, it calls `onTokenStateChange` once.
  - Positions are stored **normalised to the map size** (`x / mapWidth`, `y / mapHeight`).
  - Token size is `minCellSize * tokenState.size`, so it is expressed in grid cells.
  - The token image uses a no-op `hitFunc`, so only the token outline is hittable.
  - Remote changes animate with react-spring. The user's own edits skip the animation.
- **State replication (v1)** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/src/hooks/useNetworkedState.ts
  - State is debounced (default 500 ms).
  - The client diffs the new state against the last synced copy and emits `${event}_update {id, changes}`. It falls back to the whole state when there is no baseline.
  - There are no versions or timestamps, so the effective rule is last write wins.
  - Persistence is debounced at 500 ms, and only the map owner writes to the DB. [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/src/network/NetworkedMapAndTokens.tsx
- **Pointer sync (the transient channel)** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/src/network/NetworkedMapPointer.tsx
  - `sendTickRate = 50` ms (about 20 Hz), driven by `requestAnimationFrame`.
  - Messages go out with `socket.volatile.emit("player_pointer")`, meaning they may be dropped.
  - The receiver lerps between the previous and newest positions over a 50 ms window.
- **Grid (v1)** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/src/types/Grid.ts and https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/src/helpers/grid.ts
  - `GridType = "square" | "hexVertical" | "hexHorizontal"`.
  - `GridMeasurementType = "chebyshev" | "alternating" | "euclidean" | "manhattan"`.
  - `inset {topLeft, bottomRight}` is normalised 0..1 over the map image. This is how the grid is aligned to a pre-drawn grid.
  - `size` holds the number of columns and rows.
  - Hex cells use offset coordinates and convert to cube coordinates for rounding and distance.
  - Measurement rules:
    - "alternating" is `max + floor(0.5*min)`. The code comment ties it to 3.5e and Pathfinder, so it is the 5-10-5 rule.
    - Hex distance is cube Manhattan divided by 2.
    - Euclidean distance is pixel distance divided by cell size.
- **Grid rendering (v1):** a single `Rect` with `fillPatternImage` (repeating PNG tiles for square and hex), not many line nodes. [SRC] https://raw.githubusercontent.com/owlbear-rodeo/owlbear-rodeo-legacy/main/src/components/konva/Grid.tsx
- **Other v1 features (not examined in depth):**
  - Konva components exist for Fog, Ruler, Drawing, Note, Pointer, TokenLabel and TokenStatus. [SRC] (directory listing) https://github.com/owlbear-rodeo/owlbear-rodeo-legacy/tree/main/src/components/konva
  - A TensorFlow model in `src/ml` counts the grid cells on uploaded maps. [SRC] (README)

### 1b. v2 (owlbear.rodeo)
`docs.owlbear.rodeo` returned **HTTP 403** to my fetcher, so I read the **MIT-licensed SDK source** instead. [SRC] https://github.com/owlbear-rodeo/sdk
- **Item model** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/types/items/Item.ts
  - Every item has `id, type, name, visible, locked, createdUserId, zIndex, lastModified, lastModifiedUserId, position, rotation, scale, metadata, layer`, plus optional `attachedTo, disableHit, description`.
  - `metadata` is `Record<string, unknown>`. [SRC] https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/types/Metadata.ts
  - Layers: `MAP, GRID, DRAWING, PROP, MOUNT, CHARACTER, ATTACHMENT, NOTE, TEXT, RULER, FOG, POINTER, POST_PROCESS, CONTROL, POPOVER`.
- **Image items** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/types/items/Image.ts, https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/types/items/ImageGrid.ts and https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/types/items/ImageContent.ts
  - An image item carries `image {width, height, mime, url}` and **`grid {dpi, offset}`**. Each image declares how many of its own pixels make one grid cell, so maps and tokens of any resolution size correctly on the scene grid.
- **Scene grid** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/types/Grid.ts and https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/api/scene/SceneGridApi.ts
  - `GridType = SQUARE | HEX_VERTICAL | HEX_HORIZONTAL | DIMETRIC | ISOMETRIC`.
  - `GridMeasurement = CHEBYSHEV | ALTERNATING | EUCLIDEAN | MANHATTAN`.
  - The scale is a string such as "5ft", parsed into `{multiplier, unit, digits}`.
  - API: `snapPosition(pos, sensitivity?, useCorners?, useCenter?)` and `getDistance(from, to)`.
  - Non-Euclidean measurement types return whole cells. [SECONDARY] (search snippet of the docs grid page)
- **Players** [SRC] https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/types/Player.ts
  - `{id, connectionId, role: "GM"|"PLAYER", selection?: string[], name, color, syncView, metadata}`.
- **Interactions (live drag channel)**
  - The SDK sends **Immer patches** (`produceWithPatches`) via `OBR_INTERACTION_UPDATE_ITEM_INTERACTION` and returns `[update, stop]`. [SRC] https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/api/InteractionApi.ts
  - The docs describe an "interpolated snapshot system": high-frequency updates apply locally, are sampled at a lower rate for the network, and receivers buffer and interpolate. Interactions stop sending network traffic after 30 s. [SECONDARY] (search-index snippet of the docs at https://docs.owlbear.rodeo/extensions/apis/interaction, seen via the mirror owlbear-docs.pages.dev. Not read directly.)
- **Broadcast:** `sendMessage(channel, data, {destination: "REMOTE"|"LOCAL"|"ALL"})` is an ephemeral, non-persisted channel. The SDK doesn't document size or reliability. [SRC] https://raw.githubusercontent.com/owlbear-rodeo/sdk/main/src/api/BroadcastApi.ts
- **Server architecture:**
  - Each game is isolated on its own server. [SECONDARY] https://blog.owlbear.rodeo/owlbear-rodeo-2-0-dev-log-4/
  - The real-time engine was rebuilt, and custom compression cut bandwidth by 45–65%. [SECONDARY] https://blog.owlbear.rodeo/owlbear-rodeo-2-0-beta-patch-10/

**Lessons for us**
1. Split the **transient channel** (drag previews, pointer, AoE preview; lossy and throttled) from the **persisted channel** (the dropped position; reliable and versioned).
2. Store positions in **grid units, not pixels**, so a re-uploaded or rescaled map doesn't move tokens.
3. Don't drive drags through React state. Mutate canvas nodes during the drag and commit once at drop.
4. Store images on the server. v1's local-storage and peer-to-peer approach failed in production.
5. Handle concurrent edits with versions, at least last-writer-wins with a version check.
6. Use a single grid draw call. Grid alignment is offset plus cell size in image pixels (equivalent to v2's dpi).

---

## 2. Foundry VTT (current version: **v14**, API 14.371)
- **Canvas:**
  - The canvas is WebGL via **PixiJS**. [SRC] (v13 and v14 API index text via search) https://foundryvtt.com/api/v13/classes/foundry.canvas.Canvas.html
  - The PixiJS v8 upgrade was deferred out of v13. [SECONDARY] https://foundryvtt.com/releases/13.332
  - **Foundry is desktop-first.** It is "designed for mouse and keyboard", **Safari is not supported**, and the requirements page doesn't mention mobile. [SRC] https://foundryvtt.com/article/requirements/
- **Sync:** `game.socket` is a Socket.io connection, and the server relays all events. [SECONDARY] https://foundryvtt.wiki/en/development/api/sockets
  - v13 shows **drag rulers to other users**, depending on token disposition and permission. [SECONDARY] https://foundryvtt.com/releases/13.334
  - Exactly what is streamed during a drag is [UNVERIFIED].
- **Grid types:** Gridless, Square, Hex Rows odd/even (pointy-top) and Hex Columns odd/even (flat-top). The default is 100 px per square.
  - A Grid Alignment tool and background offset X/Y line up the grid with a grid drawn into the map image. [SRC] https://foundryvtt.com/article/scenes/
- **Diagonal rules (`CONST.GRID_DIAGONALS`):**
  - EQUIDISTANT (1): the PHB 5e rule.
  - EXACT (√2).
  - APPROXIMATE (1.5).
  - RECTILINEAR (2).
  - ALTERNATING_1 (1,2,1…): the DMG 5-10-5 variant.
  - ALTERNATING_2 (2,1,2…).
  - ILLEGAL.
  - [SRC] https://foundryvtt.com/api/variables/CONST.GRID_DIAGONALS.html and the doc comments in https://unpkg.com/@league-of-foundry-developers/foundry-vtt-types@12.331.5/src/foundry/common/constants.d.mts
- **Templates:**
  - Up to v13, Measured Templates came in Circle, Cone (default **about 53°**, configurable 1–360), Rectangle and Ray (one square wide, widenable).
  - Placement is click-drag-release. Shift+wheel rotates, and Ctrl+wheel gives fine rotation. Templates snap to cell centres and intersections by default.
  - Cone ends can be "round" (the default) or "flat". [SRC] https://foundryvtt.com/article/measurement/
  - **In v14, Measured Templates were removed** and Scene Regions do the job instead. Regions add a "Grid Shape" (an explicit set of cells) and can be **attached to tokens**. [SRC] https://foundryvtt.com/releases/14.356 and https://foundryvtt.com/releases/14.359
- **Which cells a template covers:**
  - The default algorithm highlights a cell **if its centre lies inside the template shape**. [SECONDARY] https://foundryvtt.com/packages/grid-aware-templates (module author's description)
  - v12+ adds a core setting, "Grid Based Template Shapes", for grid-shaped templates. [SECONDARY] same page
  - Whether tokens count as inside a Region by centre or by area is [UNVERIFIED]. The v14 release notes don't say.
- **Targeting UX:** the Select Targets tool. Click to target, shift-click to add more, and drag a box to target every token inside it. The Token HUD also has a target toggle. [SRC] https://foundryvtt.com/article/tokens/
- **Token size:**
  - Size is width and height in grid units. [SRC] https://foundryvtt.com/article/tokens/
  - On hex grids, a token-shape option chooses the footprint: `ELLIPSE_1/2, TRAPEZOID_1/2, RECTANGLE_1/2`. The doc comments only say "Variant 1/2". [SRC] (constants .d.mts above and https://foundryvtt.com/api/variables/CONST.TOKEN_SHAPES.html)
  - The exact cell patterns of each shape are [UNVERIFIED].

---

## 3. Roll20 and others (brief)
- **Roll20:**
  - The new Measure tool has Line, Square, Circle and **Cone (adjustable angle)**. Shapes measure from centre or edge, and a measurement can be "Broadcast to Others". [SRC] https://blog.roll20.net/posts/new-measure-tool-shows-aoe-and-shapes/
  - The help centre returned 403.
  - Page-level diagonal modes are "D&D 5E/4E Compatible" (diagonal = 1), "Pathfinder/3.5E" (1.5, rounding down), Euclidean and Manhattan. [SECONDARY] (forum and wiki via search) https://wiki.roll20.net/Ruler
  - Targeting is macro-driven: `@{target|Name|attr}` prompts the user to click a token. [SECONDARY] https://wiki.roll20.net/Roll_Guide
  - Hex sizing for large creatures is a known pain point. [SECONDARY] (forum)
- **D&D Beyond Maps (WotC's own VTT):** has AoE templates and fog. I found **no evidence** that it auto-targets tokens inside templates. [SECONDARY] https://www.dndbeyond.com/posts/1816-the-official-d-d-vtt-navigating-maps-on-d-d-beyond
- **Fantasy Grounds:** a community extension auto-targets creatures in a placed template by parsing "X-foot cone" or "X-foot radius" from the spell text. [SECONDARY] https://forge.fantasygrounds.com/shop/items/3024/view
- **Alchemy RPG and Shmeppy:** I found no primary documentation on AoE or targeting. [UNVERIFIED] (skipped)
- **Improved Initiative:** an initiative tracker with no battle map, so not relevant here. [UNVERIFIED] (not re-checked)
- **Takeaway:** the major VTTs treat templates as geometry plus a highlight. Spell-driven templates that select targets automatically (our feature) are rare, and only Foundry and its systems do it well. That is a differentiator, but **the coverage rule must be explicit and configurable**. [INFERRED]

---

## 4. Rendering choice for React 19

| | react-konva (Konva 10) | PixiJS 8 + @pixi/react 9 | Plain SVG | Raw Canvas 2D |
|---|---|---|---|---|
| Current version | react-konva **19.3.2** / konva **10.13.0** [SRC npm] | pixi.js **8.23.0** / @pixi/react **9.0.0** [SRC npm] | n/a | n/a |
| React 19 | **Yes.** react-konva tracks React minor versions: 19.3.x needs react `^19.3.0`, and **19.2.x needs `^19.2.0`**. The project is on 19.2.7, so pin react-konva 19.2.x or bump React to 19.3.1 (the latest). [SRC] https://registry.npmjs.org/react-konva/latest, https://registry.npmjs.org/react-konva/19.2.0, https://github.com/konvajs/react-konva | **Yes.** @pixi/react 9 peer is `react >=19.0.0` (React 19 only). [SRC] https://registry.npmjs.org/@pixi/react/latest | native | native |
| Bundle (min+gz) | konva 57.7 KB plus react-konva 44.6 KB (includes react-reconciler), about **102 KB** [SRC] bundlephobia API | pixi.js **282 KB** for the full bundle (tree-shaking reduces this, amount [UNVERIFIED]) plus @pixi/react 7.8 KB [SRC] bundlephobia API | 0 | 0 |
| Hit testing | Built in per shape. Custom `hitFunc` is possible, and `listening(false)` skips shapes. Hit detection is **skipped during drag** unless `Konva.hitOnDragEnabled` is set. [SRC] https://konvajs.org/docs/performance/All_Performance_Tips.html | Built-in event system. `hitArea` and `interactiveChildren=false` help. [SRC] https://pixijs.com/8.x/guides/concepts/performance-tips | DOM pointer events, free and accessible | Hand-written |
| Touch / pinch | Touch events built in. The official pinch-zoom sample uses two-touch distance and centre. [SRC] https://konvajs.org/docs/sandbox/Multi-touch_Scale_Stage.html | Pointer events. Pinch is DIY or a plugin [UNVERIFIED] | Native pointer events plus `@use-gesture/react` 10.3.1 (peer react >=16.8) [SRC npm] | DIY |
| Large images | Canvas element = viewport size, so the canvas-size limit doesn't bite. The decoded bitmap still costs memory. "Mobile Safari has a hard canvas memory ceiling" [SRC Konva tips] | Needs the image as a **GPU texture**. WebGL2 MAX_TEXTURE_SIZE ≥8192 on only **79% of Android** devices (≥16384 on 7%), so an 8k map fails on about 1 in 5 Androids without tiling. [SRC] https://web3dsurvey.com/webgl2/parameters/MAX_TEXTURE_SIZE | Browser-managed `<image>` | Same as Konva |
| Best at | Up to a few thousand interactive shapes with dragging, transformers and good ergonomics | Thousands of sprites, filters, lighting and fog shaders | Up to a few hundred nodes, styling, accessibility | Maximum control and minimum bytes |

**Recommendation: react-konva.** Owlbear v1 proved the model at this scale. It has built-in drag, hit detection and touch, costs about 100 KB gz, and has no WebGL texture-limit or context-loss exposure on low-end Androids.
- PixiJS is overkill for 50–100 tokens, and the texture limit is a real phone risk.
- SVG would work, but pan and zoom over an 8k `<image>` plus per-frame highlight restyling of DOM nodes is likelier to jank on phones. That is [INFERRED]; I found no benchmark.

**Konva tips that apply** [SRC] https://konvajs.org/docs/performance/All_Performance_Tips.html
- Keep the number of layers small. Konva warns above 5 because each layer is a canvas.
- Put `listening(false)` on the background and grid layer.
- Use `cache()` for complex static groups such as the grid, the background and token badges.
- Use `perfectDrawEnabled(false)`.
- Move a dragged node to a dedicated layer during the drag.
- Hide off-screen nodes after a pan or zoom.
- Consider `Konva.pixelRatio = 1` on weak retina phones.

---

## 5. Real-time sync patterns
- **Optimistic local apply plus server authority, last-writer-wins per property.**
  - Figma's server is the authority. It keeps the latest value per object property, and same-property conflicts are won by whoever the server hears from last.
  - **The client discards incoming server values for a property that still has an unacknowledged local edit**, which avoids flicker.
  - New object IDs embed the client ID.
  - [SRC] https://www.figma.com/blog/how-figmas-multiplayer-technology-works/
- **Stream versus drop:**
  - Owlbear v1 committed tokens only on drop (debounced 500 ms) and streamed only the pointer, at 20 Hz on a volatile channel. [SRC] (files above)
  - Owlbear v2 streams interactions as throttled snapshots with receiver interpolation. [SECONDARY]
  - Snapshot-interpolation math: at 10 Hz the minimum receiver delay is 100 ms, about 150 ms with jitter, and more if packet loss is tolerated. [SECONDARY] https://gafferongames.com/post/snapshot_interpolation
  - **For us: stream drag previews at about 15 Hz (66 ms) on a transient topic, interpolate on receipt, and persist only on drop.** [INFERRED]
- **Spring STOMP specifics** [SRC]
  - **Broker-to-client order is NOT guaranteed by default** because the outbound channel is a thread pool. `registry.setPreservePublishOrder(true)` fixes this per session at a small cost.
  - Inbound order needs `setPreserveReceiveOrder(true)`. https://docs.spring.io/spring-framework/reference/web/websocket/stomp/ordered-messages.html
  - `sendTimeLimit`, `sendBufferSizeLimit` and `messageSizeLimit` are tunable. STOMP clients split frames at 16 KB.
  - The simple broker is **single-instance only**. Scaling out needs a relay broker such as RabbitMQ. https://docs.spring.io/spring-framework/reference/web/websocket/stomp/configuration-performance.html
  - Even with ordering on, carry a `version`/`seq` on every map message and drop stale ones client-side. [INFERRED]
- **Small deltas, not whole state:**
  - The app currently broadcasts the whole encounter on every change. Map traffic should get **its own destinations and payloads**: about 100-byte JSON deltas, plus a REST snapshot with a version on (re)connect. [INFERRED]
  - Owlbear v1 already moved to diffs (`_update {id, changes}`). [SRC]
- **Two people dragging the same token:**
  - Options are (a) last-writer-wins by server arrival with versions (Figma, Owlbear v1), or (b) a soft lock: `DRAG_START` announces "X is moving this" and others see a badge. The lock auto-expires (for example after 3 s without a heartbeat), and the server still accepts last-writer-wins. [INFERRED]
  - (b) is friendlier for "anyone may move anyone".

---

## 6. Grid geometry (Red Blob Games)
[SRC] https://www.redblobgames.com/grids/hexagons/ and https://www.redblobgames.com/grids/hexagons/implementation.html
- **Coordinates:**
  - Use cube `(q, r, s)` with `q + r + s = 0` for algorithms.
  - **Store axial `(q, r)`** and derive `s = -q - r`.
  - Offset coordinates fit rectangular maps but make the maths awkward. Doubled coordinates are an alternative for rectangles.
- **Distance:** `(|dq| + |dr| + |ds|) / 2`, which equals `max(|dq|, |dr|, |ds|)`. On a hex grid, range in feet = hex distance × 5.
- **Hex to pixel** (layout matrices; `size` = centre-to-corner):
  - Pointy-top: `x = size·(√3·q + √3/2·r)`, `y = size·(3/2·r)`.
  - Flat-top: `x = size·(3/2·q)`, `y = size·(√3/2·q + √3·r)`.
  - Pixel to hex uses the inverse matrices. Pointy: `q = (√3/3·x − 1/3·y)/size`, `r = (2/3·y)/size`. Then apply cube rounding.
- **Rounding:** round q, r and s separately, then recompute the component with the largest rounding error from the other two.
- **Line drawing:** use `N = distance` and `hex_round(lerp(a, b, i/N))` for i = 0..N. Nudge the endpoints by `(+1e-6, +1e-6, −2e-6)` to avoid ambiguous edges.
- **Range:**
  - All hexes within N: loop `q ∈ [−N, N]`, `r ∈ [max(−N, −q−N), min(N, −q+N)]`. There are `1 + 3N(N+1)` hexes in total.
  - For two ranges, intersect per axis.
  - Use a BFS flood fill when obstacles matter.
- **Rotation by 60°:** `(q, r, s) → (−r, −s, −q)`, which is useful for snapping cones and lines to hex directions.
- **Square-grid circle fill:** use the tile-centre test `dx² + dy² ≤ r²` over the bounding box. Circles look better centred on vertices when the radius is a whole number. [SRC] https://www.redblobgames.com/grids/circle-drawing/
- **Multi-cell creatures on hex grids:**
  - The DMG table (see §7) gives Large = 3 hexes, Huge = 7 and Gargantuan = 12+. [SECONDARY / UNVERIFIED]
  - Geometric reading: 3 is a triangle of mutually adjacent hexes, 7 is a centre hex plus ring 1, and 12 is the 3-triangle plus its surrounding ring of 9. [INFERRED]
  - Foundry exposes Ellipse, Trapezoid and Rectangle variants instead. [SRC] (names only)
  - Roll20 and Fantasy Grounds users report misaligned large hex tokens. [SECONDARY]

---

## 7. D&D 5e (2014) grid rules
**Primary text read:** the 2014 Basic Rules on D&D Beyond (free, but not open-licensed). The DMG and XGtE are not in the SRD, so §7.4–7.5 rely on [SECONDARY] sources.

### 7.1 Playing on a Grid (PHB variant; also in the 2014 Basic Rules) [SRC] https://www.dndbeyond.com/sources/dnd/basic-rules-2014/combat
- Each square is 5 ft. Convert speed to squares by dividing by 5.
- Entering any square, **including a diagonal one**, costs 1 square, so diagonals count 5 ft. Difficult terrain costs extra.
- You can't move diagonally across the corner of a wall or large tree. The text says this rule favours smooth play over realism and points to the DMG for a more realistic option.
- **Range on a grid:** start counting from a square **adjacent to one** creature and stop **in the space of the other**, by the shortest route. This handles different creature sizes for free. It equals `min over occupied-cell pairs of chebyshev(cellA, cellB)` × 5 ft under the 5-ft diagonal rule. [INFERRED]
- **Size and space** (same page):

  | Size | Space |
  |---|---|
  | Tiny | 2½×2½ ft |
  | Small | 5×5 |
  | Medium | 5×5 |
  | Large | 10×10 |
  | Huge | 15×15 |
  | Gargantuan | 20×20 or larger |

  - A Large creature can squeeze through a 5-ft space at a movement cost, with disadvantage.
- **Reach:** most creatures have 5 ft reach. Some, typically larger than Medium, have more, as stated in their descriptions. [SRC] same page
  - The Reach weapon property adds 5 ft. [SRC] https://www.dndbeyond.com/sources/dnd/basic-rules-2014/equipment

### 7.2 Areas of Effect (PHB / SRD 5.1 / 2014 Basic Rules) [SRC] https://www.dndbeyond.com/sources/basic-rules/spellcasting (redirects to basic-rules-2014)
- **General:** effects spread in straight lines from a point of origin. A location is outside the area if no unblocked straight line reaches it, and only **total cover** blocks those lines.
- **Cone:** extends from the origin in a direction you choose. **Its width at any point equals that point's distance from the origin.** The stated size is its maximum length. The origin is **not** included unless the caster decides otherwise.
  - So the full angle is 2·atan(0.5) ≈ **53.13°**, which matches Foundry's default of about 53°. [INFERRED]
- **Cube:** the origin lies **anywhere on a face** of the cube. The size is the side length. The origin is not included unless the caster decides otherwise.
- **Cylinder:** the origin is the **centre of a circle** of the given radius, on the ground or at the effect's height. The origin is included.
- **Line:** runs straight from the origin up to its length, with a given width. The origin is not included unless the caster decides otherwise.
- **Sphere:** the radius extends outward from the chosen origin. The origin **is** included.
- **Range:** targets must be within range.
  - **Self** range on cones and lines means the origin must be **you**.
  - Once cast, effects aren't limited by range unless the spell says otherwise.

### 7.3 DMG variant diagonals (5-10-5) [SECONDARY]
- The first diagonal counts 5 ft, the second 10 ft, and so on. The count continues across intervening orthogonal moves.
- The DMG places this in chapter 8, "Using Miniatures". The page is cited as 251 on a Roll20 forum and is [UNVERIFIED].
- Sources: https://www.enworld.org/threads/diagonals.392650/ and https://cyborgsandmages.gitbook.io/streets-of-waterdeep/modifikacii-pravil/variant-rules/diagonals
- Equivalent formula: `max(dx, dy) + floor(min(dx, dy) / 2)`, matching Owlbear v1's "alternating" and Foundry's ALTERNATING_1. [SRC] (code and constants)

### 7.4 DMG: areas of effect on a grid; creature size on hexes [SECONDARY]
- **Choose a grid intersection as the point of origin**, then follow the shape's normal rules.
- **"If an area of effect is circular and covers at least half a square, it affects that square."** This wording is quoted in forum posts attributed to DMG chapter 8. Forum readers say it applies only to circles (spheres and cylinders) and that the DMG is silent for other shapes.
  - Source: https://www.dndbeyond.com/forums/dungeons-dragons-discussion/rules-game-mechanics/215700-2024-aoe-changes (via search summary). Not read in the book.
- **Creature Size and Space (DMG table):**

  | Size | Squares | Hexes |
  |---|---|---|
  | Tiny | 4 per square | 4 per hex |
  | Small / Medium | 1 | 1 |
  | Large | 4 (2×2) | **3** |
  | Huge | 9 (3×3) | **7** |
  | Gargantuan | 16 (4×4) or more | **12** or more |

  - Seen only in search summaries of unofficial DMG reproductions, plus forum posts saying a Large creature "takes up 3 hexes". **Treat this as [UNVERIFIED] until someone checks a physical DMG.**
- **Reliability:** medium. The half-square wording is consistent across several independent forum quotes, but I could not read it in the DMG itself.

### 7.5 Xanathar's Guide: "Areas of Effect on a Grid" (about p. 85–86; sources disagree) [SECONDARY]
- **Template method:**
  - A square is included if **any part** of it is under the template. A square that only touches the template's edge is not included.
  - A creature is in the area if it occupies an included square.
  - Without a grid, a creature is affected if any part of its base is overlapped.
  - For cones and lines from a caster, the template extends from the caster in any position the normal rules allow.
- **Token method:** areas are counted in whole squares.
  - Circles become squares, so a 10-ft radius becomes a 20-ft square.
  - Cones have length/5 rows. The first row is 1 square adjacent to the origin, and each row adds 1.
  - Lines run orthogonally or diagonally.
- **Sources:** https://dnd-notes-7fb.pages.dev/mechanics/cli/variant-rules/spellcasting-xge (a third-party transcription) and D&D Beyond forum quotes (search summary). Commenters agree you should use **one** method per table rather than mixing DMG and XGtE.
- **Note:** rpgbot attributes the half-square-for-all-shapes rule to the **2024** DMG. Don't import it as 2014 rules. [SECONDARY] https://rpgbot.net/new-guide-to-dnd-5es-area-of-effect-rules/

---

## 8. Images
- **Client-side crop and resize:**
  - `react-easy-crop` 6.2.5 (MIT, peer react >=16.4) handles crop UI. [SRC npm]
  - `createImageBitmap(file, {resizeWidth, resizeHeight, resizeQuality:"high", imageOrientation:"from-image"})` resizes and applies EXIF rotation. Safari's per-option support is [UNVERIFIED]. [SRC] https://developer.mozilla.org/en-US/docs/Web/API/Window/createImageBitmap
  - Apply the circle mask at render time (Konva `clipFunc`) and store a square image. [INFERRED]
- **WebP encoding:**
  - `canvas.toBlob(..., "image/webp")` is **NOT supported on Safari or iOS Safari**. It works on Chrome 50+ and Firefox 96+, and Safari silently falls back to PNG. [SRC] https://caniuse.com/mdn-api_htmlcanvaselement_toblob_type_parameter_webp
  - **Options:**
    - Accept PNG or JPEG output on iOS. A 256–512 px token is small either way.
    - Lazy-load `@jsquash/webp` 1.5.0 (WASM, Apache-2.0, about 0.9 MB unpacked) on the upload screen only. [SRC npm]
    - Re-encode server-side in Java. TwelveMonkeys reads WebP but **cannot write** it [SECONDARY], so this needs a native libwebp wrapper.
  - Always check `blob.type` after `toBlob`. [INFERRED]
- **Map images:**
  - An 8000×8000 RGBA image decodes to about 256 MB, which is too much for many phones. [INFERRED arithmetic]
  - Store a capped "display" version, for example 4096 px on the longest side, and optionally the original for desktop.
  - iOS limits a canvas element to 4096×4096. [SRC] https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/canvas
  - The WebGL texture limits above also argue for 4096.
- **Storage while no host is chosen:**
  - **Postgres `bytea`:**
    - Up to 1 GB per value, the same SQL interface, transactional, and included in backups.
    - Costs server memory and makes backups slower, so it suits small files rather than 100 MB+.
    - Source: https://wiki.postgresql.org/wiki/BinaryFilesInDB [SRC]
    - Fine for tokens (under 100 KB) and acceptable for a few-MB maps at this scale. [INFERRED]
  - **Filesystem:** fast, but files and DB rows can drift apart and it needs a volume on the host. [SRC same page]
  - **S3-compatible:** **MinIO's community repo is now "no longer maintained"** and source-only, with no new binaries, under AGPLv3. [SRC] https://github.com/minio/minio
    - Don't pick MinIO by default. Put an `ImageStorage` interface in front so we can switch to whatever object store the chosen host offers. [INFERRED]
- **Caching:** serve images at **content-hash URLs** (for example `/api/images/{sha256}`) with `Cache-Control: max-age=31536000, immutable`. Use `no-cache` for anything mutable. [SRC] https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Cache-Control
- **Default class icons:**
  - **game-icons.net** is under **CC BY 3.0**, with credit to the authors, for example "Icons made by Lorc, Delapouite… available on https://game-icons.net". For websites, put a link on a credits page. Editing and recolouring are allowed.
  - Sources: [SRC] https://game-icons.net/about.html and https://game-icons.net/faq.html
  - Which icon best represents each of the 13 classes still needs choosing; I did not check icon coverage per class. [UNVERIFIED]
  - **Official D&D class icons** (D&D Beyond art) are WotC IP. The Fan Content Policy forbids using WotC logos and trademarks without written permission and requires an "unofficial" notice. Do not use them. [SRC] https://company.wizards.com/en/legal/fancontentpolicy

---

## 9. Recommended architecture sketch

### 9.1 Rendering (frontend)
- **react-konva** on one `Stage`:
  - (1) a static layer with the background image and grid. It has `listening(false)`, is cached, and redraws only on map change.
  - (2) a token layer.
  - (3) an overlay layer for range ring, AoE template, highlights, drag ghost and remote drag ghosts.
- Pan and zoom by transforming the stage, with a hand-written pinch handler as in the Konva sample.
- Hold token positions in a **small external store** (Zustand-like or a ref map), **not** React Query and not React context. React Query only loads the snapshot.
- During a drag, mutate the Konva node directly. Commit on drop.
- Draw the grid as **one `Shape` with a custom `sceneFunc`**, or as a cached pattern. Don't create one node per cell.

### 9.2 Data model (sketch, all distances in grid units)
```
battle_map(id, encounter_id UNIQUE, grid_type SQUARE|HEX_POINTY|HEX_FLAT,
           cols, rows, cell_px (on background image), offset_x_px, offset_y_px,
           feet_per_cell DEFAULT 5, diagonal_rule FIVE|FIVE_TEN_FIVE|EUCLIDEAN,
           aoe_rule CELL_CENTER|DMG_HALF_CIRCLE|XGE_ANY_PART, background_image_id NULL,
           version BIGINT)
map_token(id, map_id, combatant_id (encounter participant/monster instance),
          col/q INT, row/r INT          -- anchor cell (top-left for squares; axial for hex)
          size_cells INT                 -- 1 (Tiny..Medium), 2, 3, 4 (from creature size)
          image_id NULL, hidden BOOL, version BIGINT, updated_by, updated_at)
aoe_template(id, map_id, owner_user_id, shape SPHERE|CYLINDER|CONE|CUBE|LINE,
             origin_x, origin_y (grid units; intersections = integers),
             direction_deg, size_ft, width_ft NULL, source_ref (spell/action id),
             attached_token_id NULL, status PREVIEW|CONFIRMED, created_at)
image_asset(id, sha256 UNIQUE, mime, width, height, bytes BYTEA | storage_key,
            kind TOKEN|MAP, created_by, created_at)
```
- Name labels and class icons are derived from the combatant or character, not stored on the token. [INFERRED]

### 9.3 Sync protocol (STOMP)
- **Persisted (reliable):**
  - Client sends to `/app/maps/{mapId}/ops`, for example `{op:"MOVE", tokenId, to:{c,r}, baseVersion, clientOpId}`.
  - The server applies the op, bumps the token and map version, writes to the DB, and publishes `/topic/maps/{mapId}` `{op:"MOVED", tokenId, to, version, by, clientOpId}`.
  - Other ops: `ADD`, `REMOVE`, `TEMPLATE_CONFIRMED`, `MAP_UPDATED`.
- **Transient (lossy, not persisted):**
  - Topic `/topic/maps/{mapId}/live` carries `DRAG {tokenId, x, y, by, seq}` at ≤15 Hz, plus `DRAG_END`, `AOE_PREVIEW {shape, origin, dir, by}` at ≤15 Hz, and `PING`.
  - The server relays these without touching the DB and rate-limits per session.
  - Receivers interpolate and expire a ghost after about 1 s of silence.
- **Client-side rules:**
  - Apply ops optimistically.
  - Keep a per-token "pending clientOpId" and ignore remote updates for that token until its ack arrives (Figma's rule).
  - Drop any message whose `version` is ≤ the version already held.
- On connect or reconnect: `GET /api/maps/{mapId}` returns the snapshot with its version, then apply deltas.
- Keep these out of the existing whole-encounter broadcast. Initiative and HP changes keep their current channel.
- Consider `setPreservePublishOrder(true)`.

### 9.4 Grid math (one pure TS module, unit-tested)
- **Square:**
  - `cellAt(px)` and `cellCenter(c, r)`.
  - `distanceCells(a, b, rule)`: Chebyshev for the PHB rule, `max + floor(min/2)` for 5-10-5, or Euclidean.
  - `rangeFeet(tokenA, tokenB)` = min over occupied-cell pairs × feet_per_cell.
- **Hex:** axial storage, cube algorithms, Red Blob conversions, distance, rounding and line drawing.
- **Footprints:**
  - Squares: an n×n block.
  - Hex: 1/3/7/12 cluster patterns. The PO needs to decide this.

### 9.5 AoE coverage rule
1. **Build the template polygon in grid units from the spell data:**
   - Sphere or cylinder: a circle of radius r around the origin.
   - Cone: an isosceles triangle with length L and end width L (flat end), or a 53.13° sector (round end).
   - Cube: a square of side s with the origin on one face.
   - Line: a rectangle of length L × width W from the origin.
2. **Snap the origin:**
   - Default to grid intersections (DMG).
   - Cones, lines and cubes with Self range start on the edge of the caster's space (PHB/XGtE).
   - Rotation is free, with optional snapping to 45° (square) or 30°/60° (hex).
3. **Compute coverage per cell** with a pluggable rule, chosen per map:
   - `CELL_CENTER`: cell centre inside the polygon (Foundry's default). Cheapest.
   - `DMG_HALF`: covered area ≥ 50%, computed by sub-sampling, for example 4×4 or 8×8 points per cell. This is the DMG rule for circles. Use `CELL_CENTER` or `DMG_HALF` for other shapes.
   - `XGE_ANY_PART`: overlap area > 0. A square that only touches the edge doesn't count.
4. **A creature is affected if any of its occupied cells is affected.** Show the affected cells and highlight the affected tokens live.
5. **Cost:** a 60-ft cone covers about 150 cells, so 150 × 16 samples ≈ 2,400 point-in-polygon tests per pointer move, which is trivial at 60 fps. [INFERRED]
6. **Exclude the caster** for cones, lines and cubes unless the caster opts in. This follows the PHB rule that the origin is not included.

### 9.6 Targeting UX
- When the user picks a spell or attack, draw a range ring computed with the map's diagonal rule. On square grids under the 5-ft rule this is a square of cells. [INFERRED]
- Mark each token eligible only if `rangeFeet ≤ range` and the spell's target filter passes. Ineligible tokens get `opacity 0.4` and `listening(false)`.
- Tap to toggle a target, then confirm.

---

## 10. Main performance techniques
1. Use three Konva layers at most. The static layer has `listening(false)` and is cached.
2. Draw the grid in one `sceneFunc`.
3. Set `perfectDrawEnabled(false)` on tokens.
4. Never put drag frames into React state. Mutate nodes directly and commit on drop.
5. Throttle network sends with `requestAnimationFrame` plus a 66 ms gate. Interpolate on receive.
6. Send ≤100-byte deltas with versions. Load the full snapshot over REST.
7. Cap the map display image at 4096 px. Use 256–512 px token images, preloaded and decoded once, shared through an image cache keyed by sha256.
8. Hide off-screen tokens after a pan or zoom.
9. Optionally set `Konva.pixelRatio` to `min(devicePixelRatio, 2)` on phones. [INFERRED]
10. Compute AoE coverage with a precomputed cell bounding box. Re-run only when the template moves more than a quarter of a cell or rotates more than 1°.
11. Use content-hash URLs with immutable caching.
12. Put map ops on a separate STOMP topic so the whole encounter is not re-serialised on every move.

---

## 11. Open questions for the product owner
1. **Diagonal rule:** PHB 5 ft everywhere, the DMG 5-10-5 variant, or Euclidean? Should it be a per-map setting?
2. **AoE coverage rule:**
   - Which default: cell centre (Foundry), DMG half-square, or XGtE any-part?
   - Should the DM be able to switch per map?
   - Should players see why a token is or isn't included?
3. **Cone shape:** flat triangle or rounded sector?
4. **AoE origin snapping:** grid intersections only (DMG), or free placement?
5. **Hex grids:**
   - Pointy-top or flat-top, or both?
   - Use the DMG's 3/7/12-hex footprints (needs checking against a physical DMG), or approximate?
6. **Token placement:** always snap to cells, or allow free placement with snapping as an option? Is a gridless mode needed?
7. **Concurrent drags:**
   - Last-writer-wins silently, or show a soft lock ("Aria is moving the goblin")?
   - May the DM override a lock?
8. **Lingering AoEs:** should areas persist on the map (Cloud of Daggers, Spirit Guardians attached to a token, Moonbeam that moves), or exist only to resolve a single cast?
9. **Eligibility beyond range:**
   - Should targeting check creature-type filters ("humanoid"), self or ally rules, and sight?
   - Line of sight and total cover need walls, which are out of scope. Confirm that.
10. **Hidden monsters and fog:** may the DM place monsters hidden from players? (Not in the brief.)
11. **Map images:**
    - Size and file limits, for example 4096 px display cap and a 15 MB upload limit?
    - Is a map per encounter enough, or do we need a reusable map library?
    - Who may upload?
12. **Elevation and flying:** should the app ignore the third dimension, treating spheres and cylinders the same in 2D?
13. **Tiny creatures:** allow four per cell, or one?
14. **Image storage before hosting:** is Postgres `bytea` acceptable for now, behind a storage interface?
15. **Credits:** where does the CC BY attribution page for game-icons.net live in the app?
