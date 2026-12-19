# Vectoring

The phone guides the pilot along a flight plan by voice. At every GPS fix it works out the
heading to fly, and speaks it for the pilot to match on the OSD. Whether the pilot is going
forward or back along the plan is worked out from how the aircraft moves: there are no
switches and nothing to configure on the radio. Forwarding RC commands or listening for voice
commands may be future improvement.

It works with every telemetry setup, the EdgeTX telemetry mirror included. It only runs on
LIVE flights, and only once the aircraft has reported that it is armed.

## What the design rests on

Assumptions:

- Each telemetry frame type arrives every 1 to 9.6 s, depending on the ELRS settings.
  GPS, attitude, battery and flight mode come round-robin, one of each per cycle. Only the
  link statistics come often (about 4 a second over the mirror). Frames also may get lost, so
  times come from a clock, not from counting fixes.
- These aircraft may fly without a magnetometer. The attitude yaw (the OSD heading) follows the
  ground track: it matches the bearing between consecutive fixes within 0.1 to 1.2°
  (median). So the heading spoken is the ground track to fly, and no wind correction is
  needed.
- `flight.track` already holds every position with a fix, in order.
- The CRSF flight mode tells whether the aircraft is armed. Betaflight adds a character
  to the mode while disarmed: `*` ready to arm, `!` arming disabled, `?` GPS rescue not
  ready (`AIR*`). INAV says `OK`, `WAIT` or `!ERR` while disarmed. Failsafe alone (`!FS!`)
  doesn't tell either way. The app's CRSF decoder reads all of these; a mode it doesn't
  know still tells the armed state.

## Behaviour

- **Following the line:** the heading always points at a spot on the line, a push
  distance (600 m) ahead of the aircraft's closest point on it. This is the "pure pursuit"
  rule used for path following in robotics and autopilots. One rule covers every distance
  from the line:
  - On the line, it points along the line.
  - A little off, it points gently back toward the line: 5° at 50 m, 10° at 100 m.
  - Far off, it points more and more straight at the line: 59° at 1 km, 79° at 3 km.
    Guidance never gives up, however far away the aircraft is.

  Corners are cut on the inside, because the spot goes round the corner first.
- **Turning back:** when the aircraft consistently keeps flying backward along the line for the
  configured time and distance, the app says "Returning along route" and
  guides back along the line. Going forward again works the same way and is announced as
  "Resuming route". Until the change is confirmed, guidance carries on in the old
  direction.
- **End of the route:** "Route complete" as the end gets close. The heading then points at
  the end itself. Turning back is the usual change of direction: once the aircraft has
  flown back along the line for the reversal time and distance, guidance leads back. The
  start works the same way ("Route start").
- **Without a position:** "No position" once, then guidance resumes with the next fix.

## Components

### RouteGeometry (pure Kotlin)

- Projects the plan onto a flat local grid around its centre. Keeps the distance along the
  line (`s`) at every waypoint.
- Drops a waypoint repeated right after itself: a segment of no length has no direction.
- `closest(position, sHint, window, forward)` returns the closest point within `window` of
  `sHint`: its `s`, the distance from the line, and the line's bearing there. Among points
  about as close (within 25 m), it takes the nearest to `sHint` ahead in the direction
  `forward`. At the far end of an out-and-back on one path, that is the way back.
- `pointAt(s)`, clamped to the line's ends. `length`.

### Track times

`TrackProcessor` writes the pass time (`Pass.nowMs`) into a new `flight.trackTimesMs`,
next to `flight.track`, and resets both together.

### RouteTracker (pure Kotlin)

The state machine. Its inputs are the fixes (position, time and latest heading), the
reports of a position, the armed reports and the time at every pass. Its output is the
state, plus the cues it wants.

| State | Meaning |
|---|---|
| `DISARMED` | The aircraft reports that it is disarmed: silent |
| `FOLLOWING(forward / backward)` | Guiding along the line |
| `NO_POSITION` | No position for the no-position time (setting, default 30 s) |

**No position**

- `FOLLOWING` moves to `NO_POSITION` when no position with a GPS fix has been reported for
  the no-position time. The same position reported again counts: the aircraft stands
  still or hovers. It is no new track point, but it is a position.
- The time is checked at every pass of the operation (the heartbeat included), not only
  when a position arrives, since the point is that positions have stopped.
- The next position moves back to `FOLLOWING`, in the same direction.

**Arming**

- The tracker starts in `DISARMED`.
- Only the aircraft's own report changes it:
  - Reporting armed leaves `DISARMED`. "Armed, following <plan name>" is spoken. The
    direction is set to forward, and the tracker moves to `FOLLOWING` with a valid GPS
    position, or to `NO_POSITION` without one.
  - Reporting disarmed moves to `DISARMED` from any state.
- Nothing else does. A lost frame, a gap in the telemetry, or a lost link leaves the
  armed state as it was.
- The tracker gets the armed state from every flight mode report, not only when it
  changes. A tracker created while the aircraft is already armed starts from the last
  reported state: vectoring turned on mid-flight, or the app restarted mid-flight. The aircraft repeats the state in every telemetry cycle, so it
  gets guidance within one cycle at most.
- Failsafe alone (`!FS!`) is no report: guidance goes on through a failsafe. Failsafe
  with a disarmed character (the failsafe switch on the ground) is disarmed.
- So guidance never starts before the aircraft is connected and armed. A protocol that
  doesn't report the armed state gets no guidance.

**The closest point**

- The search is limited to a window around the previous `s`, so plans that overlap or
  cross themselves (an out-and-back on one path, a figure eight) don't jump to the other
  branch. Where the line turns back on itself within the window, the part ahead in the
  current direction is taken (see `RouteGeometry`).
- The window reaches along the line either side of the previous `s`, by the larger of:
  - the search window (setting, default 400 m);
  - the time since the previous fix × 50 m/s, plus the distance from the line.

  So it always covers the distance the aircraft can have flown since the previous fix:
  about 480 m with fixes every 9.6 s, and more after a gap. The closest point can't fall
  behind the aircraft with slow telemetry.
- With no previous `s` (the first fix, at the start or after arming), the search covers
  the whole line. Among near-equal candidates it takes the one nearest the start.
- The window can't lock the search out. Every fix is also searched over the whole line. If
  the closest point on the whole line is nearer than the one in the window by more than
  the jump margin (setting, default 750 m), it is taken instead. That covers the aircraft
  having flown out of the window while the GPS was gone: faster than 50 m/s, or with the
  first fix after the gap far off. Where the plan overlaps or crosses itself, both branches
  are about equally near, so the window still decides there. A jump to a point outside the
  window doesn't count as evidence of direction.

**The heading**

- The closest point is pushed along the line by the push distance (setting, default 600 m),
  forward or backward according to the direction, clamped at the line's ends.
- The heading is the bearing from the aircraft to the pushed point.
- The push distance should be more than the distance flown between two fixes: about 270 m
  at 100 km/h with 9.6 s fixes. Otherwise the aircraft passes the pushed point between
  fixes, and the cue swings back and forth.

**Gaps**

A gap is a fix interval of more than 1.5 × the median of the recent intervals. Across a gap
the position on the line moves as usual, but the movement doesn't count as evidence of
direction.

**Evidence of direction, at each fix**

The only evidence is the movement along the line since the previous fix (Δs):

- Δs of at least +20 m is forward, and at most −20 m is backward.
- A smaller Δs is no evidence either way: it neither adds to a count nor resets it.

**Changing direction**

- The first backward Δs while going forward starts a count, and the other way round.
  Guidance carries on in the current direction meanwhile.
- A Δs for the current direction resets the count. So the count only runs while `s` keeps
  moving against the direction: decreasing all the time when going forward, increasing
  all the time when going backward, apart from moves under 20 m.
- The direction changes when both hold:
  - the reversal time (setting, default 10 s) has passed since the count started;
  - the Δs against the direction adds up to the reversal distance (setting, default 150 m).

**Ends**

- When the pushed point reaches the end in the current direction, "Route complete" is
  spoken once (going backward: "Route start"): with the default push distance, 600 m
  before the end. There is nothing else special about the
  ends: the pushed point stays at the end, and the direction only changes by the usual
  rule.

### VectoringMonitor

A `FlightOperation.Monitor`, like `ZoneMonitor`.

- It runs while vectoring is on, a plan is active, and the flight is LIVE. It feeds the
  tracker every new track point with its time, every report of a position with a GPS fix
  (the same position again included), and the armed state from every flight mode report.
- It keeps the guidance in `flight.vectoring` for the map.
- **When a heading is spoken:**
  - the target heading, rounded to 5°, has moved by 10° or more since the last cue;
  - or the aircraft's heading has been 20° or more off the target at 2 fixes in a row (a
    repeat);
  - never more often than every 4 s.
- **Reassurance:** in `FOLLOWING`, when no cue has been spoken for the reassurance period
  (setting, default 30 s), the current heading is spoken anyway. So the pilot hears the app
  is working even while flying exactly on the line, when nothing else would be said.
- **Line of sight:** the heading cues and the reassurance also carry the lowest altitude
  with a free radio line of sight to the antenna, from the terrain readouts
  (`flight.terrain.minLosAltitude`). It is the number the min-LOS readout shows, measured
  as set for the terrain readouts (above the takeoff point or above sea level). It is left
  out without terrain data, and when the last terrain result is older than 15 s.
- **Terrain without a screen:** the data service computes the terrain readouts through a
  live flight even with no screen on, so the line of sight stays current with the phone in
  a pocket. Otherwise they are computed only while the map shows them.
- It emits `Event.Vector(cue)`. The cue (`VectorCue`) carries what is said: the heading,
  the distances, the line of sight, the plan name.

### Alerts

- **Cues:**
  - "Heading zero four five": digits spoken one by one.
  - "Heading two seven zero, route 400 meters": when more than 300 m from the line.
  - "On route, heading zero four five": the reassurance. More than 300 m from the line it
    doesn't say "On route": "Heading zero four five, route 400 meters".
  - The distance left along the route is not spoken, in the reassurance or in "Returning
    along route". The toasts and the map readout show it.
  - The line of sight ends the heading cues and the reassurance, rounded up to 10 m:
    "Heading zero four five, arlos 130". "arlos" is RLOS (radio line of sight) written so
    that TTS reads it as one word: written "RLOS" or "rlos", it is spelled out letter by
    letter, which takes longer than "line of sight". It is always in metres, so the unit is
    left out. Below the reference: "arlos minus 20".
  - "Armed, following <plan name>".
  - "Returning along route", "Resuming route", "Route complete",
    "Route start", "No position".
- **Toasts:** every spoken cue is also shown as a toast while the map is open, like the
  zone and traffic warnings: `MapsActivity` turns each `Event.Vector` into a long toast,
  with short text from `Alerts.shortVector`. For example `HDG 045°`,
  `On route · HDG 045° · 2.1 km`,
  `HDG 270° · route 400 m`, `Armed · <plan name>`, `Returning · 2.1 km`, `Resuming route`,
  `Route complete`, `Route start`, `No position`. The toasts leave the line of sight out:
  the map has its own min-LOS readout.
- **Order:** everything is queued and said in the order it comes, warnings and vectoring
  alike, and nothing is dropped. A heading that comes while something else is being said
  follows it: the heading right after "Armed" or "Returning" is the one the pilot needs
  most. Cues would fall behind only if they came faster than they are said (a heading
  takes about 3–3.5 s, 4–5 s with the distance to the line); with a position every few
  seconds they keep up.

### The active plan

- The pilot picks the active plan before the flight, in the manage-flight-plans dialog of
  the settings ("Make active for vectoring"). At most one plan is active. The Vectoring
  section of the settings shows it, and opens the same dialog.
- Deleting the active plan leaves no active plan.
- Its id is kept in the preference `vectoring_plan_id`, and reaches the operation through
  the environment, like the plans do.
- A change of the active plan takes effect at the next arming. While armed, the tracker
  keeps the plan it armed with.
- With vectoring on and no active plan, there is no guidance, and the map readout says
  `VECTOR · NO PLAN`.

### Map

- The active plan is drawn thicker, even when hidden. The pushed point is marked with a
  ring.
- A readout under the compass heading shows, while following, the target heading and the
  distance left along the line in the current direction: `HDG 045° · 2.1 km`, with
  `· RETURN` going backward. Otherwise it shows the state: `VECTOR · DISARMED`,
  `VECTOR · NO POSITION`, `VECTOR · NO PLAN`, and before connecting
  `VECTOR · <plan name>`.

### Settings: a Vectoring section

| Setting | Default | Range |
|---|---|---|
| Vectoring | off | |
| Active flight plan | none | chosen in Manage flight plans |
| Spoken cues | on | |
| Push distance | 600 m | 100–1000 m |
| Reversal distance | 150 m | 50–500 m |
| Reversal time | 10 s | 0–60 s |
| Search window | 400 m | 50–2000 m |
| Jump margin | 750 m | 0–2000 m |
| Reassurance period | 30 s | 10–120 s |
| No-position time | 30 s | 10–120 s |

- **Search window:** the least distance along the line, either side of the aircraft's
  last point, where the closest point is looked for first. The window grows beyond it to
  cover the distance flyable since the previous fix.
- **Reassurance period:** the longest silence while following the line. When nothing has
  been said for this long, the heading is spoken.
- **No-position time:** how long without a position before "No position" is spoken. The
  warning is unsettling, so it should be real: the default is long enough to ride out
  lost frames, and the minimum is above the longest interval between fixes (9.6 s).
- **Jump margin:** how much nearer a point outside the search window must be for the
  search to take it instead. 0 always takes the nearest point on the whole line.

## Testing

1. **Unit tests** for `RouteGeometry` and `RouteTracker`, on synthetic fixes and times:
   - **Plan shapes:** a straight out-and-back, an L-shape, a square loop ending where it starts, a
     figure eight.
   - **Turning:** turning back, and forward again; turning at the end and the start.
   - **Arming:** silent until armed is reported; "Armed" announced, then forward; arming
     without a GPS fix; lost frames and gaps not changing the armed state; a tracker
     created while the aircraft is already armed.
   - **Things that must not turn the direction:** an orbit, and slow flight into a
     headwind.
   - **Reassurance:** spoken after the period of silence on the line, and not when other
     cues keep coming.
   - **Position:** far from the line and back, gaps in the fixes, no position, and a GPS
     gap long enough to leave the window.
2. **A harness over real logs:** `VectoringLogHarnessTest`, a JVM test, run locally. It
   reads the logs from a folder given in a system property, and is skipped when none is
   given: `-Dvectoring.logs=<folder>`. The report goes to `build/vectoring-harness.txt`.
   - It decodes each `.tlm` with the app's CRSF parser.
   - The logs have no times. The link statistics frames come at a steady rate, so they
     are the clock; their rate is found for each log from the distance between fixes over
     the ground speed.
   - Each flight (from armed to disarmed) is guided along its own outbound track,
     simplified: up to the fix farthest from where it was armed.
   - It reports the delay before the turn back is confirmed, the changes of direction the
     aircraft didn't then keep to (it went on less than 300 m, or to the end), how often a
     heading is spoken, and how far the headings were from the way the aircraft went. That
     is done for a range of push distances, reversal distances and reversal times.
   - Results, over 34 flights out and back of 1.3 to 18 km: with the defaults, the turn
     back is confirmed a median 15 s after the farthest point (90th percentile 19 s). On
     the way out, on the line, a heading is spoken about 1.4 times a minute. A reversal time of
     5 s confirms 4 s sooner with as many unkept changes; 250 m or 20 s take 2 to 11 s
     longer, with a fifth to a half fewer. Most changes after the turn back were real: the
     aircraft went on that way. The headings were 3° from the way out. On the way back they
     were mostly 4 to 10° off when the pilot flew back along the line, and more when the
     pilot flew home direct, away from it.
   - Push distance: against 300 m, the default of 600 m speaks fewer headings (3.1 a
     minute against 3.8, over the whole flight), and on the way back its headings are
     nearer the way the aircraft went (a median 20° off against 33°), for 0.6° more on the
     way out.
3. **On a phone**, with the debug app only:
   - The debug link, with generated logs and real logs played at their real length
     (`--ei duration`).
   - The cues checked by ear.

## Phases

1. `RouteGeometry`, `RouteTracker` and their unit tests.
2. The log harness: tune the defaults.
3. Track times, the armed state from the CRSF flight mode suffix, `VectoringMonitor`,
   `Event.Vector`, `Alerts`, the settings, and choosing the active plan in the dialog.
4. The map: the active plan, the pushed point and the readout.
5. Flight tests.

## Later

- Wind correction for aircraft with a magnetometer. These are detected by the heading
  consistently differing from the track on straight stretches.
- Turn warnings ahead of corners, and distance callouts.
- Voice commands ("vector home", "vector resume") with Vosk, limited to a phrase list.
  In a first test on a desktop, the small English model recognised the commands it was
  given. False triggers, noise and the phone itself are not tested yet.
