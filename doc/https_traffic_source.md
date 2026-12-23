# HTTPS traffic source

A second source of nearby aircraft, next to FlightRadar24. It is a protocol, not one service:
it can be pointed at any provider which speaks it. The login is Firebase's email and password
login, the aircraft come as JSON over HTTPS. Both sources can be on at the same time; an
aircraft which both report is shown, and warned of, once.

The app names no provider and has no default for any of the settings. Use your own account.

## Setting it up

*Settings > Nearby Aircraft*, entries starting with *HTTPS source*:

| Setting | Meaning |
|---|---|
| Username, password | The account at the provider. The username is an email address. |
| URL | The whole address of the aircraft request, e.g. `https://traffic.example.com/v1/traffic`. Only `https://` is accepted. |
| API key | The provider's Firebase Web API key, for the login. |
| User-agent | Sent with every request, the login included. |

All of them are required. Until they are all there nothing is sent, and the switch says what is
missing: "Not running: user-agent missing". The user-agent is required because Android would
otherwise send its own, which names the phone's model.

*Test connection* logs in with the password (never with tokens kept from an earlier login, which
would hide a wrong password), asks for the aircraft around the phone, and shows how many there
are, or the error.

The search radius, the altitude ceilings, the warning distance and the poll interval apply to
both sources.

## Behaviour

- **Colors:** red aircraft come from FlightRadar24 only, orange ones from the HTTPS source only,
  magenta ones from both. A tap on an aircraft names its sources too.
- **Aircraft on the ground** (status `GROUNDED`) are left out. Any other status, or none, is
  shown.
- **Unknown altitude:** the aircraft is shown and warned of whatever the ceilings, and the
  warning says "altitude unknown".
- **Traffic warnings** are given for the closest aircraft of the merged list. The same aircraft
  is warned of about once per poll interval, though updates come twice as often with two sources.
  A closer one is warned of at once.
- **Stale data:** silence must not be taken for an empty sky. When a source has brought nothing
  for 60 s (three poll intervals, if that is longer), its aircraft are taken off the map, with a
  toast, and speech during a live flight: "Traffic data lost, HTTPS source", or just "Traffic
  data lost" when both are gone. The cause does not matter: no network, a server error, a refused
  login, no phone position. During a flight it is repeated every 2 minutes, and said at once
  when a flight begins without data. "Traffic data restored" follows when it is back. An answer
  with no aircraft in it is data. A source which is off or not set up is not lost.

## The same aircraft in both sources

`TrafficMerger` takes two aircraft for the same one when the callsign or registration of one is
the callsign or registration of the other, whatever the case and punctuation. The HTTPS source
gives no registration, but light aircraft often send theirs as callsign: `LYABC` there is `LY-ABC` in
FlightRadar24. Positions are not compared.

- Each aircraft is matched once at most.
- An aircraft without a callsign and registration matches nothing. It is shown twice when both
  sources have it: better than hiding one.
- Position, altitude, speed and track come from the newer fix; type, registration and route from
  whichever source has them, FlightRadar24 first.
- An HTTPS position with an accuracy worse than 500 m (typical of aircraft without ADS-B, seen at
  about 1000-1200 m) is used only when FlightRadar24's is more than 30 s older.

## Protocol

### Login

Firebase Identity Platform, REST:

| Step | Request | Answer used |
|---|---|---|
| Login | `POST https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=<API key>`, JSON `email`, `password`, `returnSecureToken: true` | `idToken`, `refreshToken`, `localId` (the uid), `expiresIn` |
| Refresh | `POST https://securetoken.googleapis.com/v1/token?key=<API key>`, form `grant_type=refresh_token`, `refresh_token` | `id_token`, `refresh_token`, `user_id`, `expires_in` |

- The token is refreshed 5 minutes before it expires, and when the aircraft request is answered
  with 401 or 403 (then the request is made once more).
- The last tokens are kept, so a restart of the app needs no new login: a token still valid is
  used as it is, an expired one is refreshed, and only a refused refresh leads to a login with the
  password.
- A refused login (wrong password, disabled account...) ends the polling until the settings
  change or a connection test succeeds: repeating it could lock the account. "Too many attempts"
  is not a refusal and is tried again later.

### Aircraft

```
GET {URL}?viewport=S,W,N,E&show_grounded=true&uid=<uid>
Authorization: Bearer <ID token>
Content-Type: application/json
Cache-Control: no-cache, no-store, must-revalidate
Pragma: no-cache
```

The viewport is the box around the search radius, around the phone, in degrees with 5 decimals.
The altitude ceiling is not sent, but applied in the app: the server might leave out aircraft at
an unknown altitude.

The answer is a JSON list. An aircraft is an array:

| Column | Value | Unit |
|---|---|---|
| 0 | id, usually the ICAO address | |
| 1 | feed it comes from (not used) | |
| 2 | transponder type (not used) | |
| 3 | aircraft type, a category such as `JET` | |
| 4 | time of the position | Unix seconds |
| 5, 6 | latitude, longitude | degrees |
| 7 | altitude; -31999 ft in metres: unknown | m |
| 8 | vertical rate | m/s |
| 9 | accuracy of the position; 0 for ADS-B | m (assumed) |
| 10 | accuracy of the altitude (not used) | |
| 11 | course | degrees |
| 12 | ground speed | m/s |
| 13 | status: `AIRBORNE`, `GROUNDED` | |
| 14 | turn rate (not used) | |
| 15 | callsign | |

It may also be an object with the names `id`, `aircraftType`, `lastUpdate`, `latitude`,
`longitude`, `altitude`, `verticalRate`, `accuracy`, `course`, `groundSpeed`, `status` and
`callSign`. The list may begin with the id of the batch, or be the member `traffic` of an object.
An aircraft without a position or its time is left out. An answer in which nothing can be read is
a failure, not an empty sky.

### Errors

A failed fetch keeps the last aircraft until they are stale. Without a network the next try
comes after the poll interval; after an error status of the server the wait doubles with each
failure in a row, up to a minute.

## Where the account is kept

`HttpsTrafficStore` keeps the account and the last tokens in a preferences file of their own
(`https_traffic`), encrypted (AES-GCM) with a key in the Android Keystore, which never leaves the
phone. The file is left out of Android's backup. If it cannot be decrypted, the account counts as
empty and the switch says so. Changing the username, the password or the API key forgets the
tokens. None of these is written to the log, and the fields are not offered to password managers.

The provider gets the phone's approximate position (the viewport) with the account's uid, every
poll interval while the source is on. It gets nothing about the drone.

## Components

| Class | Does |
|---|---|
| `api.HttpsTrafficAccount` | The settings, and what is wrong with them |
| `api.FirebaseAuth` | Login, refresh, the tokens |
| `api.HttpsTrafficClient` | The aircraft request and its answer |
| `api.Http` | One HTTP request; tests answer it themselves |
| `ingestion.HttpsTrafficSource` | Turns the answer into `Aircraft` |
| `ingestion.TrafficPoller` | Polls a source (FlightRadar24 too), and hands over `Sample.Traffic` |
| `manager.HttpsTrafficStore` | The encrypted account and tokens |
| `operation.TrafficMerger` | One list out of two |
| `operation.processors.TrafficProcessor` | Finds stale feeds, keeps the merged list |
| `operation.monitors.AircraftMonitor` | Traffic warnings |
| `operation.monitors.TrafficFreshnessMonitor` | "Traffic data lost" and "restored" |

## Limits

- The app needs Android 9 or later.
- An aircraft with different names in the two sources is shown twice.
- The time of a position is not checked: an aircraft is shown as long as its source reports it.
- The altitude is taken as it comes; which reference it has is up to the provider.

## Tests

- **Unit:** `FirebaseAuthTest`, `HttpsTrafficClientTest` (with a recorded answer,
  `app/src/test/resources/traffic/https_sample.json`), `TrafficPollerTest`, `TrafficMergerTest`,
  `TrafficFreshnessMonitorTest`, `AircraftMonitorTest`.
- **On a device:** `HttpsTrafficE2ETest` runs the source in the service against a mock provider
  inside the test, with the account in the phone's keystore. It needs no account and no network,
  and puts the settings back afterwards.
- **By hand, against a mock** (debug builds accept `http://127.0.0.1` as the host of the URL): run a mock
  provider on the computer, then

  ```
  adb reverse tcp:8080 tcp:8080
  adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd trafficauth --es url http://127.0.0.1:8080
  ```

  makes the source log in there instead of at Google's servers, until the app is restarted. The fetches
  are logged under the `Traffic` tag.
