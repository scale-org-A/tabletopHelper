# TabletopHelper: feature ideas (December 2026)

## 1. Purpose and sources

A menu for deciding what to build next. It compares TabletopHelper with 18 platforms and with what players and DMs ask for in public. Each idea gives who offers it, its value to our users, how it fits our architecture, its performance cost, its size and its risks. Section 3 lists what we already do, checked in the code, so nothing here proposes an existing feature. Read sections 2, 3 and 6 first; use Parts A and B for detail.

**Sources and their limits.**
- The competitor survey and the community-wishes survey were both compiled on 2026-12-11. Most competitor facts link to official changelogs, docs and blogs. Some come from search-result extracts of pages that block automated fetching (the Roll20 help centre, Owlbear's site, World Anvil). Items marked "widely known" in that survey were not re-checked.
- The survey's feature matrix had an "Us" column guessed from a brief. It is wrong in places: for example, it says we have an encounter builder with difficulty, and we don't. Section 3 replaces it with what the code shows.
- Reddit could not be read (fetches blocked, mirrors down). Demand evidence leans on D&D Beyond forums, EN World, the Roll20 blog, Foundry package pages and telemetry, app stores and accessibility press. There are no vote counts. Strength ratings (★ to ★★★) are the researcher's judgement of how often a wish recurs.
- Code checks were greps and reads of `frontend/src` and `backend/src/main/java` on the same date, including the uncommitted M27 phase 0 and 1 work. "Not found" means a search came up empty, not a proof.

## 2. Market snapshot, 2025-2026

- **Hosting has become free or cheap.** Fantasy Grounds went free to host and play in November 2025 ([GamingOnLinux](https://www.gamingonlinux.com/2025/11/fantasy-grounds-virtual-tabletop-vtt-is-now-free-to-play)). Alchemy launched a free unlimited tier the same month ([Alchemy](https://alchemyrpg.com/)). D&D Beyond Maps is free to host ([DDB changelog](https://www.dndbeyond.com/changelog)). Roll20 still charges $5.99-$14.99 a month, with dynamic lighting on paid tiers ([Roll20 feature breakdown](https://help.roll20.net/hc/en-us/articles/360037774633-Feature-Breakdown)). Charging for core combat is now hard to justify.
- **D&D Beyond Maps is catching up quickly on basics.** It added polygonal fog (January 2026), hidden token names (February), shared 3D dice (February), conditions synced with sheets (July), bloodied and dead token effects (August), and condition icons with AC on tokens (September) ([DDB changelog](https://www.dndbeyond.com/changelog)). It still has no walls or line of sight. Its mobile in-person play app, planned for early 2027, is the closest future rival to our phone-at-the-table model ([DDB mid-year update](https://www.dndbeyond.com/posts/2223-mid-year-update-d-d-beyonds-2026-development)).
- **3D is a dead end, even for Wizards of the Coast.** Project Sigil stopped development in October 2025 and its servers shut on 31 October 2026 ([Sigil Sunset FAQ](https://dndbeyond-support.wizards.com/hc/en-us/articles/42550438974868-Sigil-Sunset-FAQ)).
- **2024 rules are the default elsewhere.** D&D Beyond defaults to 2024 content and can't hide it. Some 2014 players say this makes them less likely to keep subscribing ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/general-discussion/206832-turning-off-or-disabling-2024-content?page=7)). Roll20's 2025-2026 automation work is on its 2024 sheet ([Roll20 2025 recap](https://blog.roll20.net/posts/what-you-missed-in-2025-on-roll20/)). A strict 2014 tool fills a real niche.
- **AI is rare and divisive.** D&D Beyond turned its planned "Rules Assistant" into ordinary semantic search (August 2026). Owlbear's computer-vision auto-fog is the main shipped AI feature ([Owlbear 2.4](https://blog.owlbear.rodeo/owlbear-rodeo-2-4-release-notes/)). Quest Portal's AI game-master assistant draws mixed reactions ([Quest Portal](https://www.questportal.com/)). AI session summarisers cost $9-27 a month and invent events ([EN World](https://www.enworld.org/goto/post?id=9712566)).
- **In-person play is getting attention.** Examples: Foundry's "Onsite Play" module (2026, "physical dice, automated consequences") ([Foundry](https://foundryvtt.com/packages/onsite-play)); a paid Obsidian plugin that puts turn order on players' phones by QR code ([Obsidian forum](https://forum.obsidian.md/t/dm-screen-put-the-turn-order-clocks-and-map-on-your-players-phones/122245)); D&D Beyond's planned in-person app.
- **Campaign tools and VTTs are merging.** World Anvil launched a built-in VTT in December 2026 with auto-generated session reports ([World Anvil news](https://blog.worldanvil.com/newsletter/world-anvil-news-december-2026/)). D&D Beyond added Journals and Scene Prep notes.
- **What power users add to Foundry:** dice (Dice So Nice 55%, Dice Tray 42%), animations (Sequencer 33%), map triggers (32%), weather (29%), token art (28%) and elevation (27%) ([Foundry 2026 review](https://foundryvtt.com/article/year-in-review-2026/)). Presentation dominates. Rules automation (Midi-QOL) is the other big draw.

## 3. Already ours

Checked in the code. Several are things competitors only shipped in 2026, or still lack.

| Strength | Where it lives | How it compares |
|---|---|---|
| Concentration checks roll automatically on any damage, at DC max(10, half damage). A failure, 0 HP or incapacitation ends the spell. The spell's conditions, effects and summons go with it. | `encounter.state.ConcentrationCheck.dcFor`, `EffectApplier.afterDamage`, `endConcentration` | DDB, Roll20 without scripts, Owlbear and Improved Initiative lack this. DMs use sticky notes ([EN World](https://www.enworld.org/goto/post?id=8268361)). |
| Conditions expire on their own. The end rules are after N rounds, start or end of a named creature's turn, concentration, repeat save, HP regained, on damage and manual. `TurnProcessor` applies them at turn boundaries. A campaign setting decides whether players roll their own repeat saves. | `encounter.state.EndRule`, `TurnProcessor`, `Campaign.promptPlayerRepeatSaves` | DDB only added basic condition tracking in July 2026 ([DDB post](https://www.dndbeyond.com/posts/2212-condition-tracking-comes-to-the-maps-vtt)). |
| Multi-target save resolution. One cast rolls each target's save, applies full or half damage, resistances and immunities, and makes each concentration check. | `rules.combat.Resolver.resolve(effect, targets)` | FG does this natively; Foundry needs Midi-QOL; DDB doesn't. Targets come from lists today. Map templates are M27 phase 4. |
| Hidden creatures leave no trace for players: no ID, name, turn or log text. Monsters lose AC, bestiary ID, spells and pools in the Player View. The DM can rename any participant. | `EncounterViews.playerView`, `HiddenNames`, D245, D235 | DDB leaked hidden monster names on hover ([DDB bug](https://www.dndbeyond.com/forums/d-d-beyond-general/bugs-support/242308-hidden-monster-names-are-accessible-by-the-players)). |
| Health Status (Unharmed, Injured, Bloodied, Down) in place of monster HP, with a per-campaign switch for exact HP. | `encounter.HealthStatus`, `Campaign.showExactMonsterHp` | DDB added bloodied token effects in August 2026. |
| DM undo of any number of commands, with redacted log text for players. | `UndoService`, `CommandRecorder` | The survey found undo only in Roll20 and Foundry. |
| Legendary action counter, legendary resistance, Lair turn on initiative 20. | `InlineMonsterActions`, `LegendaryResistanceService`, `LairTurnRow`, D163 | Foundry needs a module; DDB is partial. |
| Turn economy pips (action, bonus, reaction, object interaction). Reaction menu off-turn. Shield and Counterspell reaction prompts. Ready logs its trigger. | `TurnEconomyBar`, `ReactionMenu`, `ReactionPrompt`, `StandardActionService` | Reaction reminders exist only as add-ons elsewhere ([Foundry](https://foundryvtt.com/packages/reactions-remembered)). |
| Players' phones as the live combat companion. Visible turn order, "This Turn" card, greyed options with the reason, reconnect banner. | player `EncounterSessionPage`, `ConnectionStatus` | The community's ★★★ wish. Others offer an initiative-only link. |
| Encounter results written back to sheets, previewed and chosen by the DM. | `EncounterResults`, `WriteBackService`, D166 | DDB syncs HP live; others do it by hand. |
| Monsters added mid-fight from the map's side panel, with initiative rolled on arrival. Duplicates numbered ("Goblin 3"). | `MapSidePanel`, `EncounterService` | Repeated DDB tracker complaint ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/147289-feedback-combat-tracker)). |
| The map is optional. Builder, combat and phones work without it. | M27 design (D246) | "Stop making Maps the hub" ([DDB Road Ahead](https://www.dndbeyond.com/posts/2120-the-road-ahead-join-our-journey-to-improve-the)). |
| Strict 2014 rules, with page references in the code. | `rules.*`, D161 | DDB defaults to 2024. |
| Four themes including a dark one, an `aria-live` combat log, and text-labelled condition chips. | `useTheme`, `CombatLog`, `ConditionChips` | Dark mode was Roll20's top-voted request in 2022 ([Roll20 blog](https://blog.roll20.net/posts/tactfully-tackling-the-top-ten-list/)). |

**Checked and missing or partial** (these feed Parts A and B):
- **Join by link or QR:** missing. Players type a campaign invite code on `PlayerDashboard` and a session code on `JoinEncounterPage`. No deep-link route exists, and the login page doesn't return to a requested URL.
- **Party at a glance:** partial. `CampaignDetailPage` cards show HP and AC only.
- **Encounter difficulty:** missing. `EncounterBuilderPage` shows CR per monster but no XP budget or rating.
- **XP:** a number on the sheet the player edits (`CharacterDetailsRequest.experiencePoints`). There is no DM award.
- **Physical dice:** missing. The server rolls every die. `ManualAttackForm` and Manual Modifiers let the DM enter bonuses and dice expressions, not rolled results.
- **Ad hoc saves (traps, hazards):** not found. Manual entry covers attacks only.
- **Free dice roller and hidden rolls:** missing outside combat commands.
- **Map ruler, AoE templates and token status:** missing. Tokens are initials in circles (`grid.ts`). Phases 2-4 plan images, labels, range and templates.
- **Homebrew:** `monsters.is_homebrew` exists, but nothing creates one.
- **PWA, push or vibration:** missing. There is no manifest or service worker in `frontend/public` or `index.html`.
- **Session history, export and print:** missing.

## 4. Part A: features other platforms offer that we don't

Shared assumptions for the performance notes: one Spring Boot instance, the in-memory STOMP broker, Postgres 16 on a VPS of about 2 GB, one DM and up to eight phones. Encounter state goes out as full-state broadcasts; the log and map go out as deltas. Images are stored in `bytea` with content-hash URLs.

### 4.1 Map and table presentation

#### A1. Token status on the map: HP ring, conditions and turn marker
- **What and who:** Each token shows a health ring, a few condition badges, a current-turn highlight and a concentration mark. D&D Beyond added bloodied and dead effects (August 2026) and condition icons with AC (September 2026) ([DDB changelog](https://www.dndbeyond.com/changelog)). Owlbear users install Stat Bubbles and Colored Rings ([Owlbear extensions](https://extensions.owlbear.rodeo)).
- **Value:** High. Without it the map and the combat list are two places to look; on a phone a glance beats scrolling.
- **Build:** Frontend only. The map store already pairs tokens with participants. Draw the ring from the participant's HP for PCs and from Health Status for monsters. The Player View already holds back exact monster HP unless the campaign allows it, so no new redaction is needed. Condition badges reuse the icons Phase 2 brings from game-icons.net. Fits naturally into M27 phase 2.
- **Performance:** Low. Konva redraws only the token layer. Cache each token's group and redraw it when its participant's HP, conditions or turn change. Cap badges at two plus a "+N".
- **Effort:** S. **Risks:** Clutter on small screens; offer a toggle. The DM's view must not leak exact numbers into a shared screen (see B2).

#### A2. Ruler, pings and movement measurement
- **What and who:** A private ruler, a ping that draws everyone's eye to a spot, and distance moved shown while dragging. D&D Beyond has a ruler, point and ping ([DDB support](https://dndbeyond-support.wizards.com/hc/en-us/articles/46385180954772-Ruler-Point-and-Ping)). Roll20 added measure-on-movement in 2025 ([Roll20 2025 recap](https://blog.roll20.net/posts/what-you-missed-in-2025-on-roll20/)). Foundry V13 has waypoints and movement types ([Foundry 2025 review](https://foundryvtt.com/article/year-in-review-2025/)).
- **Value:** Medium. Players ask "can I reach it?" every turn. Phase 3 answers it for targeting; the ruler answers it for movement.
- **Build:** Phase 3's grid maths gives distances. The ruler is client-only. A ping is an ephemeral map-channel message, not saved or undoable (D246). For movement, show "25 of 30 ft" from the token's turn-start cell against the speed from `TurnEconomies`. Keep it advisory, since map moves aren't logged (D246).
- **Performance:** Negligible. Pings are rate-limited like drag previews (15 a second).
- **Effort:** S (ruler, ping), M (movement). **Risks:** Movement invites requests for difficult terrain and enforcement.

#### A3. Manual fog of war
- **What and who:** The DM hides parts of the map and reveals them as the party explores. D&D Beyond (polygonal fog, January 2026), Roll20 (Explorer Mode), Foundry, FG, Owlbear and Encounter+ all have it ([DDB changelog](https://www.dndbeyond.com/changelog), [Roll20 lighting](https://blog.roll20.net/posts/jumpgate-update-lighting-updates/)).
- **Value:** Medium-high for dungeons, mostly online. The most common map ask after walls.
- **Build:** Store fog as a list of rectangles and polygons in a JSONB column on the battle map, versioned like tokens. Send changes over the map channel as deltas. Players get a solid shape on the top Konva layer. Server side, the Player View and the map's player view leave out tokens whose centre lies under fog, through the same path as hidden tokens (D245). The DM sees fog as a tint.
- **Performance:** Low if fog stays vector: cap it at about 200 shapes and never send or render per-pixel masks, which cost phone battery. A point-in-polygon test per token per broadcast is trivial.
- **Effort:** M. **Risks:** Leaks. A token under fog must also vanish from target lists, the turn order and the log text, exactly as a hidden creature does. It is safest to treat "under fog" as "hidden" in `EncounterViews`.

#### A4. Map pins and DM scene notes
- **What and who:** Pins on the map carrying notes, DM-only or shared. Roll20 Map Pins came out of beta in February 2026 ([Roll20](https://blog.roll20.net/posts/map-pins-customization/)). D&D Beyond Scene Prep followed in August 2026 ([DDB changelog](https://www.dndbeyond.com/changelog)).
- **Value:** Medium for the DM's prep ("trap here", "DC 15 to open"); low for players.
- **Build:** A `map_pins` JSONB list on the battle map with position, text, colour and a visibility flag. Shared pins go over the map channel; DM-only pins never reach players. This pairs well with A7, where a pin could hold a prepared hazard.
- **Performance:** Negligible. **Effort:** S. **Risks:** It grows into a campaign notes system (A14). Keep pins per map.

#### A5. Handouts and image reveals
- **What and who:** The DM pushes an image (a letter, a monster portrait, a location) to players' screens. D&D Beyond (art and handout reveals, December 2025), World Anvil ("Show to Players"), Encounter+, Roll20, Alchemy.
- **Value:** Medium. At a physical table it replaces passing a laptop around; a phone shows a portrait well.
- **Build:** Reuse Phase 1's image storage (content-hash URLs, long cache). A campaign handouts table (image, title, revealed-to) and a "Show now" command, announced on the encounter topic or a campaign topic. Images load over HTTP, never STOMP.
- **Performance:** Bandwidth is the cost. Shrink in the browser to at most 2,048 px WebP before upload, as Owlbear's Storage Saver does ([Owlbear 2.4](https://blog.owlbear.rodeo/owlbear-rodeo-2-4-release-notes/)). Images in `bytea` grow the database and the backups, so set a per-campaign quota.
- **Effort:** S-M. **Risks:** DMs may upload book art, which a public host would then hold. Never offer 5etools images as a picker; that deepens our exposure.

#### A6. Walls, line of sight and dynamic lighting
- **What and who:** Walls block movement and sight; each player sees what their character sees. Roll20 (paid), Foundry, FG, Realm, Encounter+. The top missing D&D Beyond Maps feature ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-feedback/234719-request-features-for-maps/next)).
- **Value:** High online, low at a physical table.
- **Build:** Wall segments, a visibility polygon per PC, per-player fog and server-side filtering by sight. The cheap entry later is Universal VTT (`.uvtt`) import, which brings walls and lights from map makers.
- **Performance:** High. Each player would need their own Player View, which breaks the single Player View broadcast (D157), and the visibility maths runs on one server or on phones.
- **Effort:** XL. **Risks:** Scope. Keep it deferred, as M27 does, unless the app goes online-first.

### 4.2 Combat and rules

#### A7. DM-called saves and hazards
- **What and who:** The DM picks creatures and says "DC 15 Dexterity save, 4d6 fire, half on a success" or "DC 12 Constitution save or poisoned until the end of its next turn". The app rolls each save and applies the result. Monk's TokenBar does group saves ([Foundry](https://foundryvtt.com/packages/monks-tokenbar)); FG does it from its tracker; Roll20 does it with Pro scripts. The community's ★★★ AoE wish includes this case ([EN World](https://www.enworld.org/threads/what-does-your-dream-vtt-do-look-like.712474)).
- **Value:** High. Traps, hazards and abilities not in the data now fall back to manual damage, one target at a time, with the DM rolling and halving each save by hand.
- **Build:** This is mostly wiring. Add a command, for example `POST /combat/hazard`, carrying ability, DC, damage parts, "half on success", an optional condition with an `EndRule`, and targets. Build a `rules.combat.Effect` that reaches by saving throw. Run it through `Resolver` and apply it through `EffectApplier`. Concentration checks, resistances, Health Status, the log and undo (`CommandRecorder`) then all work for free. The frontend form looks like `ManualAttackForm`. Charge no turn economy, and record it as a Manual Modifier so the log shows who entered it (D164). Later it can sit behind a map pin (A4) or an area template (Phase 4).
- **Performance:** One command and one broadcast, like a spell. **Effort:** S. **Risks:** Low. Decide whether players may use it (probably DM only).

#### A8. Encounter difficulty calculator
- **What and who:** Party levels give XP thresholds. Monster XP times a count multiplier gives adjusted XP. The result is Easy, Medium, Hard or Deadly. Kobold Fight Club, Shieldmaiden, D&D Beyond, Encounter+ and Game Master 5e all have it ([KFC](https://www.github.com/fantasycalendar/kobold-plus-fight-club), [Shieldmaiden](https://shieldmaiden.app/)).
- **Value:** Medium. DMs expect it in a builder, and the survey wrongly assumed we had it.
- **Build:** Frontend only. `Monster.experiencePoints` is already stored, and the builder knows the participating PCs and their levels. Put the threshold and multiplier tables in a small data file next to `class-tables.json`, served by `content`. Show a live rating bar in `EncounterBuilderPage`, with the adjusted XP and a per-character budget hint.
- **Performance:** None. **Effort:** S.
- **Risks:** The tables come from the 2014 DMG (pp. 82-83). Bare numbers are low risk, but they aren't in SRD 5.1, so note them in the licence review. The 2014 maths is known to misjudge action economy; show it as a guide.

#### A9. Custom conditions
- **What and who:** DM-defined conditions such as "Dodging", "Marked", "Burning" or "Hexed", with a name, a short text, an optional icon and the same end rules as standard conditions. Users asked for this the moment D&D Beyond shipped conditions ([DDB post](https://www.dndbeyond.com/posts/2212-condition-tracking-comes-to-the-maps-vtt)). Foundry's Active Effects V2 is the full version ([Foundry V14](https://foundryvtt.com/releases/14.359)).
- **Value:** Medium. It covers the long tail the engine doesn't automate, without pretending to automate it.
- **Build:** Allow a `ConditionEntry` with a free-text name and no mechanical effect. It is tracked, expires and shows as a chip, and the rules engine ignores it. Store the campaign's list in JSONB on the campaign. Reuse `ConditionForm` with a "Custom" option.
- **Performance:** None. **Effort:** S. **Risks:** Users will want custom conditions with mechanics (advantage, speed 0). Those need data-driven modifiers on top of the existing `ActiveModifiers`. Hold that back.

### 4.3 Dice

#### A10. Free dice roller with hidden DM rolls
- **What and who:** Roll any expression ("2d20kh1+5", "8d6"), with public, DM-only or self roll modes. D&D Beyond's Game Log (DM rolls hidden by default) ([DDB Game Log](https://dndbeyond-support.wizards.com/hc/en-us/articles/46385444116372-Game-Log)), Foundry roll modes, World Anvil hidden rolls, Avrae's dice parser ([Avrae](https://avrae.io/commands)). Dice Tray is on 42% of Foundry installs.
- **Value:** Medium online; low in person, except for checks outside combat and secret DM rolls.
- **Build:** `rules.Dice` and `Expression` already parse dice. Add an endpoint and a dice tray on the sheet and session pages. In a live encounter, rolls go into the combat log, with DM rolls redacted for players. Outside one, a campaign roll feed (last 100 rolls) on a campaign topic.
- **Performance:** Low. Cap the expression size (dice count) to stop "1000d1000".
- **Effort:** S. **Risks:** A campaign-level topic is new infrastructure, though it is also wanted for handouts (A5), safety tools (B6) and the stash (A12). Build it once.

#### A11. Shared dice animation
- **What and who:** Everyone sees the roll land. Dice So Nice is on 55% of Foundry installs ([Foundry 2026 review](https://foundryvtt.com/article/year-in-review-2026/)). D&D Beyond shipped shared 3D dice in February 2026, then an opt-out in March. "3D dice" is on our out-of-scope list.
- **Value:** Low-medium; fun, but the opt-out shows it irritates some.
- **Build and performance:** If built, a 2D tumble of the server's result in the toast and log entry. 3D physics on eight phones drains batteries; a CSS animation costs nothing.
- **Effort:** S. **Risks:** Creep into dice skins. Make it a setting, off by default.

### 4.4 Campaign and between sessions

#### A12. XP awards and loot at the end of an encounter
- **What and who:** At the end of combat the DM awards XP, split among the PCs who fought, and drops loot into a party stash that players claim from. D&D Beyond added a Party Inventory in September 2025 ([DDB post](https://www.dndbeyond.com/posts/2050-new-party-inventory-hoard-treasure-together-on)); Roll20 has a Loot Manager (Pro beta); Shard has shops ([Shard](https://www.shardtabletop.com/)). Bulk XP awards have been asked for on D&D Beyond since 2017 ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/21387-xp-progress-bars-on-campaign-page)), and users still want "who holds what" and a treasurer role.
- **Value:** Medium-high. It closes the loop from combat to sheet, most of which Write-back already built.
- **Build:**
  - *XP:* a step in `EndEncounterModal`. Sum defeated monsters' `experiencePoints` and split them, with the DM able to edit. Apply in the Write-back transaction (`WriteBackService`, `CharacterCommands.beginWriteBack`). Flag "level up available" at the PHB thresholds (in SRD 5.1). Add a milestone button that levels the whole party.
  - *Loot:* a `campaign_stash` row (JSONB, reusing `InventoryItem` and `Currency`). Players claim into their inventory through `CharacterSheetService` and `InventoryChecks`. A split-coins button keeps the remainder in the stash.
- **Performance:** None. **Effort:** M.
- **Risks:** Lock order: stash, then character, as Write-back orders its locks. Milestone tables want XP hidden; make it a setting.

#### A13. Session history and combat recaps
- **What and who:** Past encounters, each with a short recap and the full log. World Anvil auto-generates session reports (December 2026) ([World Anvil](https://blog.worldanvil.com/newsletter/world-anvil-news-december-2026/)). AI recap tools are costly, slow, invent events, and some keep audio ([EN World](https://www.enworld.org/goto/post?id=9712566)). "Session history" is on our out-of-scope list.
- **Value:** Medium. Players forget between sessions, and our log already knows who dropped whom, the crits, spells cast and damage per PC, which AI tools can only guess.
- **Build:** On completion, summarise `combat_logs` (rounds, kills, downs, crits, damage per PC, slots spent, conditions) into JSONB on the encounter. A "History" tab on the campaign lists Completed encounters with the summary and the log, redacted for players. The DM can add a few lines.
- **Performance:** Built once, after the completing commit, from a few hundred rows; read with a paginated query.
- **Effort:** M. **Risks:** Players' summaries must come from Player View text, never the DM's (D245).

#### A14. Campaign journal with per-player visibility
- **What and who:** NPC, place and quest notes, DM-only or revealed to chosen players. D&D Beyond Journals (2026), Kanka, World Anvil, Monk's Enhanced Journal ([Foundry](https://foundryvtt.com/packages/monks-enhanced-journal)). Visibility control was the top concern on D&D Beyond's campaign wish list ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/6393-campaign-management-features-wish-list)). On our out-of-scope list; the sheet already has a per-character Journal tab.
- **Value:** Medium. Many DMs already use Obsidian, World Anvil or Kanka.
- **Build:** A `campaign_notes` table (title, markdown, visibility: DM, all or listed players), rendered with `FormattedDescription`.
- **Performance:** Negligible. **Effort:** M. **Risks:** Competing with mature tools; sanitise markdown.

#### A15. Scheduling and RSVP
- **What and who:** A next-session poll and attendance. World Anvil schedules sessions with email notices ([World Anvil](https://www.worldanvil.com/learn/rpg/campaign-manager)); scheduling is called the biggest threat to groups ([StartPlaying](https://startplaying.games/blog/posts/dnd-group-scheduling-how-to-keep)).
- **Value:** Medium; groups already use Discord and Doodle.
- **Build:** A "next session" card on the campaign: the DM proposes slots, players tick, the DM confirms. No email (we have no mail sender).
- **Performance:** None. **Effort:** S. **Risks:** Easy to ignore without notifications (A17, A19).

### 4.5 Content and homebrew

#### A16. Homebrew monsters, and an SRD-only content mode
- **What and who:** The DM creates a monster and the engine runs it. D&D Beyond (Master tier, in Maps since September 2025), Shieldmaiden, Encounter+, Avrae, Roll20, Foundry. A reviewer called missing homebrew monsters a "dealbreaker" ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/147289-feedback-combat-tracker)). On our out-of-scope list, with a CR calculator.
- **Value:** High and strategic. A licence-clean public release would ship only SRD 5.1 monsters plus homebrew, and homebrew is what makes that usable.
- **Build:** A form writing a `monsters` row with `is_homebrew = true` and an owner. Actions must use the typed template shape `MonsterEffects` reads (attack bonus, damage parts, save DC, conditions) so the engine automates them; free-text traits are shown only. Separately, a `content` loader flag that loads only SRD sources.
- **Performance:** None. **Effort:** L (the editor and validation); the SRD flag is S-M once sources are tagged.
- **Risks:** It reduces licence exposure. The risk is scope: homebrew spells and items are much larger.

### 4.6 Integrations

#### A17. Discord webhook
- **What and who:** Turn notices, recaps and rolls posted to the group's channel. D&D Beyond links Discord through Avrae ([DDB Game Log](https://dndbeyond-support.wizards.com/hc/en-us/articles/46385444116372-Game-Log)); Roll20 runs as a Discord Activity ([Roll20](https://help.roll20.net/hc/en-us/articles/25838862126359-Roll20-Discord-Activity)).
- **Value:** Medium online, low in person.
- **Build:** A webhook URL in campaign settings, stored encrypted. An async listener on `EncounterChanged` and on completion posts short Player View text. Outbound only: no bot, no OAuth.
- **Performance:** Low. A bounded queue off the request thread; drop messages when Discord rate-limits.
- **Effort:** S-M. **Risks:** Only Player View text may leave the server. Post outcomes, not rules text, so we don't republish book content to a third party.

### 4.7 Accessibility and platform

#### A18. Join by link or QR code
- **What and who:** Players join a campaign or a live encounter by tapping a link or scanning a code on the DM's screen. Owlbear and Roll20 use room or invite links; a 2026 Obsidian plugin is sold on QR joining alone. Getting everyone logged on was "the hard part" ([EN World](https://www.enworld.org/threads/what-does-your-dream-vtt-do-look-like.712474)).
- **Value:** High at a physical table: eight people typing an eight-character code on phones is the first five minutes of every session.
- **Build:** Routes `/invite/:code` and `/join/:sessionCode` that fill and submit the existing forms. `ProtectedRoute` and `LoginPage` must keep the requested URL through login; they don't today. A client-side QR library draws the code on the DM's pages. Since D245, a player whose character is in the encounter could also go straight in from the dashboard, which may matter more than the QR.
- **Performance:** None. **Effort:** S.
- **Risks:** Codes in URLs end up in history and logs; encounter codes already change per start. Guest players without accounts are a separate decision (see questions).

#### A19. Installable web app, screen kept awake, turn alerts
- **What and who:** Add-to-home-screen, the screen kept on in combat, and a notification on your turn. D&D Beyond has a mobile app and plans an in-person one; Shard runs on any device. We have no manifest.
- **Value:** High on phones: dimming screens and missed turns are everyday annoyances.
- **Build:** Step 1, a manifest, icons and the Screen Wake Lock API on session pages. Step 2, a service worker caching the static bundle only (never API or WebSocket traffic). Step 3, Web Push for "your turn": VAPID keys, a subscription table and a Java web-push library.
- **Performance:** Release the wake lock when the page hides or the encounter pauses. Push is one small request per turn.
- **Effort:** S (step 1), M (push). **Risks:** iOS allows Web Push only for Home Screen apps and has no `navigator.vibrate`. Nothing has been tested on real phones yet. All of it needs HTTPS, which waits on the Caddy step.

#### A20. Screen-reader and keyboard path through combat and the map
- **What and who:** D&D Beyond is credited with screen-reader support and dyslexia-friendly fonts ([EN World](https://www.enworld.org/posts/9893789/)); blind players find Roll20's map unusable and D&D Beyond's controls poorly labelled ([AFB AccessWorld](https://afb.org/aw/fall2026/dnd-revisited)).
- **Value:** Intense for a few users; cheap if done early.
- **Build:** We have an `aria-live` log and text chips. Add a "Map as list" panel (each visible token with distance and direction, from Phase 3's grid maths), keyboard moves for your own token, an Atkinson Hyperlegible option in `useTheme`, and axe checks in Vitest.
- **Performance:** None. **Effort:** S-M. **Risks:** Low.

#### A21. Printable sheet and JSON export
- **What and who:** Printable sheets were Roll20's fifth most-voted suggestion in 2022 ([Roll20 blog](https://blog.roll20.net/posts/tactfully-tackling-the-top-ten-list/)). D&D Beyond removed its JSON endpoints, and users want to leave with their characters ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/71065-removed-undocumented-api-endpoints-regarding?comment=66)).
- **Value:** Medium: a paper fallback, and trust.
- **Build:** A print stylesheet stacking the six tabs; JSON export of choices and state, with import replayed through `CharacterService`.
- **Performance:** None. **Effort:** S (print), M (import). **Risks:** Export IDs and choices, not 5etools text, or the export copies book content out.

## 5. Part B: features no platform offers well, but people want

#### B1. Physical dice in, automated consequences out
- **Demand:** ★★. Foundry's 2026 "Onsite Play" module exists solely for this and needs Foundry v14 ([Foundry](https://foundryvtt.com/packages/onsite-play)). FG allows manual entry. Many in-person players will not give up real dice.
- **What:** The player rolls real dice and types what they rolled (the d20, then the damage dice). The server applies AC, advantage, crits, resistances, concentration checks and 0-HP rules exactly as now.
- **Value:** High for the in-person table, our core case. It removes the main reason a dice-loving group would refuse the app.
- **Build:**
  - `Resolver` already takes an injected `Rng`, which tests script. Add an "entered dice" `Rng` that serves the typed values and refuses if they don't match the dice expected.
  - `GET /combat/attack-roll-preview` can tell the client what to roll ("2d20 with advantage; on a hit 1d8+2d6, doubled on a crit"). The form asks for the d20s, then damage on a hit.
  - A campaign setting, like `allowPlayerManualModifiers`, decides whether players may enter rolls. The log marks them "rolled at the table".
  - Start with weapon and spell attacks. Saves forced on a player would need the command to pause for input, as `ReactionOffers` does; until then the server rolls them.
- **Performance:** None. It is the same command count.
- **Effort:** M (attacks), L (all saves). **Risks:** Trust: players can type anything, which is the same trust as the real table. Undo still works because the entered values are stored with the command. It doesn't conflict with D160: entered dice are never re-rolled.

#### B2. Table display for a TV or projector, with the DM's camera
- **Demand:** ★★★. "A must for those playing a projector or tv screen on site" ([DDB Maps wishlist](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/180944-maps-wishlist)). Users want a UI-free player view in a second web page, because mirroring a laptop drops ([DDB map feedback](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/182037-map-feedback?comment=24)). Partial offers: an Encounter+ iPad add-on, Foundry modules, Owlbear's external view, and D&D Beyond's spectator view, which users say interferes with the DM's.
- **What:** A full-screen page for a TV, flat on the table or on the wall. It shows the Player View map (or no map), a large initiative strip with the current and on-deck creatures, and Health Status. There are no controls. The DM pans and zooms it from the laptop, can push "focus on this token", and can rotate it for a portrait TV.
- **Value:** High at the physical table. One shared screen means fewer phones out.
- **Build:**
  - A `/table/:encounterId` route, opened by the DM in a second window or device. The map canvas is reused with input off.
  - `EncounterSubscriptionGuard` lets the DM subscribe only to `dm-state`. It must also let the DM (or a display token) subscribe to the player `state` topic and the player map view, so all redaction stays in `EncounterViews`. Never render the DM View on a shared screen.
  - Camera messages are ephemeral and throttled on the map channel, like drag previews.
  - Optional: a short-lived read-only "display code" so a TV browser needn't sign in as the DM.
- **Performance:** One more subscriber, usually a laptop or TV rather than a phone; camera messages capped at 10 a second.
- **Effort:** M. **Risks:** Leaks if the DM page is reused; enforce the Player View server-side. Smart-TV browsers are weak; test on a laptop over HDMI first.

#### B3. On-deck and "your turn" on the phone
- **Demand:** ★★ for on-deck calls; the wider "phone as combat companion" wish is ★★★. "On deck" calls are liked everywhere; strict timers are not ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/general-discussion/172811-do-you-use-turn-time-limits-in-your-campaigns)). The Obsidian plugin and Improved Initiative's player link show turn order but not "you're next". Nothing combines it with a full sheet and DM-applied damage.
- **What:** A banner and short vibration (where supported) when your character is on deck and when your turn starts. The "This Turn" card opens by itself, and quiet screens are woken by the wake lock (A19).
- **Value:** High; it speeds play more than any rule automation.
- **Build:** Frontend only. On each new state, compare the turn with the previous one and find the next visible participant you control (character or summon) in the Player View order (D157). Vibrate where supported, or play a sound. Push for locked screens comes with A19.
- **Performance:** None. **Effort:** S. **Risks:** Hidden turns must not show; the Player View order already skips them.

#### B4. Live DM party dashboard
- **Demand:** ★★★. DMs ask for all PCs' AC, HP, passive Perception, Insight and Investigation, spell DCs, languages, conditions and resources at a glance ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/39302-dm-screen-tool), [DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/25649-dm-dashboard)). D&D Beyond's campaign page is thin; Monk's TokenBar shows AC and passive Perception only.
- **What:** One DM page per campaign: a row per character with AC, HP and temp HP, passive Perception, Insight and Investigation, spell save DC, slots left, Hit Dice left, inspiration, exhaustion, key resource pools, and a "in a live encounter" badge.
- **Value:** High, especially in person, where the DM can't see the phones.
- **Build:** `CharacterResponse` already has `passivePerception`, `spellSaveDc`, `exhaustionLevel`, skills, slots and pools. Extend `CampaignDetailPage`'s HP-and-AC cards into a table, or add a compact campaign endpoint. Poll every 30 seconds, as sheets do.
- **Performance:** Low. One query for eight characters every 30 seconds. **Effort:** S.
- **Risks:** Low. Conditions aren't written back to sheets (D166), so outside combat there are none to show.

#### B5. Group initiative and mob attacks
- **Demand:** ★★. "I don't know of any [VTT] that let me select multiple tokens and have them attack a target at once" (EN World, via the wishes survey). CombatFlow sells auto-grouping as a headline feature ([CombatFlow](https://combatflow.itch.io/combatflow)).
- **What:** Identical monsters share one initiative and one row ("Goblins ×5"). The DM picks several monsters and one target, and each makes its attack in one command.
- **Value:** Medium-high for large fights, where a DM running ten goblins is the slowest part of the round.
- **Build:**
  - *Grouped initiative:* the builder rolls one initiative for a named group, and `EncounterTurns` takes them in a block. Tie groups already exist (`tieGroup`), so the order code has a precedent.
  - *Mob attacks:* a command that loops `AttackService` over the chosen attackers and their chosen action inside the one encounter lock. That gives one broadcast and one undoable command (`CommandRecorder`). Use real rolls per attacker rather than the DMG mob table, which is not SRD.
- **Performance:** It improves things: one broadcast instead of ten. **Effort:** M.
- **Risks:** Each attacker's turn economy and legendary or recharge state must still be honoured. Grouped turns complicate per-creature end-of-turn rules; `TurnProcessor` must still run each creature's turn boundaries.

#### B6. Safety tools: anonymous X-card, lines and veils
- **Demand:** ★ (low volume, clear gap). Only community Foundry modules exist ([X-Card](https://foundryvtt.com/packages/x-card-rpg)). Roll20 recommends an anonymous shared document for lines and veils ([Roll20 blog](https://blog.roll20.net/posts/guest-blog-an-introduction-to-lines-and-veils)).
- **What:** A small "X" on every player page that alerts the DM anonymously, and a per-campaign lines-and-veils list filled in at session zero, with anonymous submissions allowed.
- **Value:** Low-medium in frequency but high when it matters. Phones make anonymity easy at a physical table, where raising a card isn't anonymous.
- **Build:** A command that publishes to the DM only (the `dm-state` path or A10's campaign topic), storing only the time. Lines and veils are a JSONB list on the campaign.
- **Performance:** None. **Effort:** S. **Risks:** Anonymity: keep the user ID out of application logs and rate-limit per campaign, not per user.

#### B7. Spotlight and turn-time stats for the DM
- **Demand:** ★, novel. Sly Flourish argues for tracking turns so quiet players aren't overlooked ([Sly Flourish](https://slyflourish.com/track_turns_the_shadowdark_way.html)); timers are divisive. The wishes survey found no tool offering it.
- **What and value:** After a fight, the DM sees average turn length per player and who acted least. Low-medium value; it helps pacing.
- **Build:** Turn advances are already logged (`TURN_ADVANCE` with `created_at`); derive durations when building the recap (A13). DM-only.
- **Performance:** None. **Effort:** S after A13. **Risks:** Feels like surveillance; private and off by default.

#### B8. Between-session downtime requests
- **Demand:** ★★. DMs run downtime by text or Discord; Bastion and downtime trackers have been requested on D&D Beyond for years ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-general/d-d-beyond-feedback/210631-bastions-on-d-d-beyond)).
- **What and value:** A player submits "5 days and 50 gp crafting a potion"; the DM approves and the sheet changes. Medium value: it keeps the campaign alive between sessions.
- **Build:** A `downtime_requests` table; approval applies gold and items through `CharacterCommands` or a DM Adjustment. Free-form by design.
- **Performance:** None. **Effort:** S-M. **Risks:** Licensing if we encode Xanathar's rules; don't.

#### B9. Riding out a bad connection, and LAN play
- **Demand:** ★★. D&D Beyond sheets "attempt to load endlessly" offline ([DDB forum](https://www.dndbeyond.com/forums/d-d-beyond-feedback/242378-offline-app-usage/previous)). In-person tables in basements and cafes have poor signal.
- **What and value:** The phone keeps the last state and holds one unsent command with clear feedback while reconnecting. Separately, a documented "table mode" runs the Compose stack on the DM's laptop with phones on local Wi-Fi. Medium value: a dropped connection mid-turn is the worst experience we can give.
- **Build:** Reconnect and full reload already exist. Add a client-generated command ID so a retried POST returns the stored result instead of running twice (`combat_commands` already records commands). That is an idempotency key, not a re-roll, so it fits D160. LAN mode needs local TLS (Caddy's internal CA) for wake lock and PWA features.
- **Performance:** Fewer duplicate commands. **Effort:** M.
- **Risks:** Trusting a local CA on phones is fiddly. Offline editing with later sync is out of reach.

**Rejected or parked**
- **3D maps or 3D physics dice:** heavy on phones, and Sigil's shutdown shows the market's verdict. Use a 2D roll (A11) instead.
- **Walls, line of sight and dynamic lighting now:** XL, and it breaks the single Player View. Parked (A6).
- **AI session summaries from audio, AI game master, AI map generation:** ongoing AI cost, privacy concerns over audio, and invented events. The non-AI recap (A13) covers the need.
- **Computer-vision auto-fog (Owlbear Forecast):** needs GPU or paid inference; manual fog (A3) is enough.
- **Built-in voice and video:** TURN relay bandwidth on a 2 GB VPS, and groups already use Discord.
- **Music and ambience library:** asset licensing, and it's on the out-of-scope list. Linking a playlist URL is the most we'd do.
- **Licensed content marketplace and D&D Beyond import:** needs licences. D&D Beyond has no API and removed its JSON, and scraping it breaks its terms.
- **Native iOS or Android apps:** a non-goal. A PWA (A19) covers most of the gap.
- **Mod or plugin API:** maintenance and security burden for a small team.
- **Full homebrew class builder:** needs a data-driven class feature system across the levelling code, so XL. Homebrew monsters (A16) come first.
- **Animations and weather effects:** battery and GPU on phones, for low value at a physical table.
- **Looking-for-group and public game listings:** needs a user base, moderation and public hosting, which waits on the licence decision.
- **Filtered bestiary for players and monster art from the mirror:** shows more 5etools content to more users, which deepens the licence exposure.
- **2024 rules, Bastions, other systems:** contrary to the 2014-only stance.

## 6. Shortlist

Ranked by value to an in-person 2014 table, against effort and risk. "QW" marks quick wins (S effort, low risk).

| # | Idea | Value | Effort | Perf. risk | Fits roadmap | Rationale |
|---|---|---|---|---|---|---|
| 1 | **A18 Join by link or QR** (QW) | H | S | None | Hosting step | Removes the first five minutes of every session; also needs login to keep the target URL. |
| 2 | **A7 DM-called saves and hazards** (QW) | H | S | None | Encounter engine; later M27 Ph4 and pins | Traps and homebrew abilities get per-target saves, half damage, conditions, concentration checks and undo through `Resolver` and `EffectApplier`. |
| 3 | **B3 On-deck and your-turn alerts** (QW) | H | S | None | Player View | Speeds every round; pure frontend on the existing turn order. |
| 4 | **A1 Token status on the map** (QW) | H | S | Low | M27 Phase 2 | Makes the map readable at a glance; data is already in the Player View. |
| 5 | **B2 Table display (TV) with DM camera** | H | M | Low | M27 Phases 1-2 | Most-requested in-person feature; the redaction is already built, only the guard and a page are new. |
| 6 | **B1 Physical dice entry** | H | M (attacks) | None | Encounter engine (`Rng`) | Wins over dice-loving tables; only Foundry has it, via a 2026 module. |
| 7 | **B4 Live DM party dashboard** (QW) | H | S | Low | Campaigns | The data exists; the DM currently sees only HP and AC. |
| 8 | **A8 Encounter difficulty calculator** (QW) | M | S | None | Encounter builder | Expected in any builder; monster XP is already stored. Note the DMG table in the licence review. |
| 9 | **A19 PWA step 1: manifest and wake lock** (QW) | M | S | Low | Hosting step | Screens stop dimming mid-fight; needs HTTPS first. Push later (M). |
| 10 | **A12 XP awards and loot at End** | M | M | None | Write-back (D166) | Closes the combat-to-sheet loop; long-standing D&D Beyond request. |
| 11 | **A13 Session history and recaps** | M | M | Low | Out-of-scope "session history" | Our automated log can produce accurate recaps that AI tools can't; it enables B7. |
| 12 | **A3 Manual fog of war** | M | M | Medium | M27 deferred list | The cheapest big map feature, if treated as "hidden" in `EncounterViews`. |
| 13 | **A16 Homebrew monsters and an SRD-only mode** | H (strategic) | L | None | Out-of-scope list | The only route to a licence-clean public host. Rank depends on whether you plan to host publicly. |

Near misses: A2 ruler and ping (fold into Phase 3), A9 custom conditions (S), B5 mob attacks (M), B6 safety tools (S), A10 dice roller (S).

## 7. Open questions for the owner

1. **Public hosting and the licence.** Will the app be hosted for anyone beyond your own group? If yes, homebrew monsters and an SRD-only content mode (A16) move to the top, and features that spread content wider (export, Discord, handouts) need care. If no, they can wait.
2. **In person or online?** Your table's main mode decides between B1, B2 and B3 (in person) and A3, A10 and A17 (online). The shortlist assumes in person first. Is that right?
3. **Who may enter physical dice?** Players for their own characters, or only the DM? Should it be per campaign, like Manual Modifiers?
4. **Players and the map at a physical table.** With a TV display, should phones still show the map, or only the character's own controls, to save battery and attention?
5. **Accounts for players.** Is a full account per player acceptable, or do you want guest players who claim a character from a link? Guests make joining easier but add security and data-ownership questions.
6. **XP or milestones?** Which do your games use? It decides whether A12 starts with XP or with the loot stash.
7. **Encounter joins after D245.** Players now only see encounters their characters are in. Should they be taken into the live encounter from the dashboard without a session code at all, leaving the code only for late joiners?
8. **Map deferrals.** If the map gets more work after Phase 4, should fog of war come before walls and line of sight? This document assumes yes.
