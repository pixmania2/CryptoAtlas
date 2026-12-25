# The server and the web app

## The programs

| Program | What it does |
|---|---|
| Server (`server`) | Serves the web app and its API, and keeps the queue of scans |
| Worker (`worker`) | Runs one scan at a time and sends back the result. The server starts it, and starts it again if it stops. One more worker tests [fixes](fixes.md) and replays the [history](drift.md), so a long job never holds up a scan |
| PostgreSQL | Holds everything. The server unpacks and starts its own copy, on a random port that only this computer can reach |

Scans run in a program of their own because they read files that nobody has checked. If one runs out of memory or
crashes, the server stays up. The worker reports every second. When it is silent for a minute, its scan goes back to
the queue once, and fails with an explanation if that happens again. Cancelling a scan ends its worker.

## What is stored

A finished scan is never changed. Scanning again adds a new one next to it. Its findings, evidence and map are written
together with its result in one step, so a scan is either completely there or not there. A replay of the past is kept
the same way. The list of activities can
only grow. Removing an application removes its scans, but not the record that it was there.

The database lives in `.crypto-atlas` in your home folder, together with its password and its logs. Copy the folder
while the server is stopped to make a backup.

## The map

`MapBuilder` in `core` draws it from the findings. Its parts come from the Maven and Gradle modules and from the
services in `atlas.yaml`. A finding belongs to the part with the longest folder that contains it.

- A certificate, its private key, the key store that holds it and the server that presents it are one node, because
  they share a public key. The two are matched by a fingerprint of the public half.
- "A change here can affect" follows the links backwards: from a key to what holds it, and on to what depends on that.
- Parts of several applications share a node only when it is the same key, library, server or algorithm.
- Test code is not on the map.

The web app stands the nodes on floors, in 3D. Each floor leans on the ones below it: servers, services, modules, keys
and libraries, and algorithms at the bottom, with a ground for each verdict. Within a floor the most serious are on the
left, so the same scan always gives the same picture.

- The solids are those of the results. A larger one has more findings, and a plain disc has none of its own.
- A link has the colour of what it leans on, so red threads lead up from whatever is weak today.
- Choosing a node sends light up the links along which a change to it spreads. Everything it can affect lights up in
  that order and the rest steps back. The links down to what the node itself uses are lit too, but nothing moves there.
- Names that would overlap are left out until you zoom in. The list beside the picture always has all of them, and
  does everything that the picture does. Without WebGL it is all there is.
- With reduced motion set in the system, nothing moves by itself.

## The results in 3D

Every finding outside of tests is one solid, and the solids move from one view to the next as you scroll. The shapes
and colours are those of the verdicts everywhere else in the app. Every view has a ground colour of its own.

| View | What the picture means |
|---|---|
| Everything | A globe. Each part has a territory as large as its share of all findings |
| Where | The same globe, unrolled into a map that keeps the areas equal |
| What | One column for each verdict. All have the same foot, so their heights compare |
| Q-Day | Each pile stands on the last year in which it matters. A crystal breaks open when that is after Q-Day |
| Plan | One pile for each step and one row for each wave. What a finished step replaces becomes a sphere |

- Only the 2,000 most serious findings are drawn. The numbers in the text always count all of them.
- The year in the Q-Day view is the last one for that algorithm in that part. Exposure shows the exact working.
- The plan is the one that the planner starts with, for 20 days of work a month.
- Without WebGL the page keeps its text, numbers and links. With reduced motion set in the system, nothing moves by
  itself and views change at once.
- three.js draws it. It is loaded only by pages with a 3D picture, and comes from the server itself like everything else.

## The pictures on the other pages

Each page opens with a coloured area that holds its most important statement and a picture of the same numbers. The
pictures are in `web/src/app/solid`, and `atlas-scene` puts one on a page.

| Page | What the picture means |
|---|---|
| Applications, Inventory | A heap with one solid for each finding, or for several when there are more than 160. In the inventory it holds what the filters let through. While a scan runs, the heap circles |
| Finding | A stack with one plate for each kind of evidence. An outline stands where there is none |
| Exposure | A hundred crystals. As many are open as the highest chance on the page has percent |
| Planner | One stair for each step, as wide as its work and as high as the risk that is left |
| Fix lab | The six steps of a test as gates. What passed all six is a sphere |
| History | The heap of the later of the two moments that are compared |
| Coverage | One tile for each file, or for several in a large project. This one is drawn without 3D |

A picture never says anything that the page does not also say in words. Screen readers skip it, it stands still with
reduced motion, and without WebGL it is left out.

## Scores and plans

They are worked out from the newest scan each time and never stored with it, so changing an assumption changes nothing
that a scan saw. A saved plan is kept as it was calculated, for comparing. Changes to assumptions, to what you say
about a part and to saved plans appear under Activity. [risk.md](risk.md) explains the calculation.

## Safety

- The server listens on `127.0.0.1` only. It checks the `Host` and `Origin` headers, so a web site that you visit
  cannot read or start anything.
- There is no login until you add an account, see below. Until then, another person who is signed in to this computer at
  the same time could open the page.
- The server refuses to start when other computers could reach it without encryption.
- The page may load scripts, styles and fonts only from the server itself.
- The worker proves itself with a random token that changes on every start.
- Only the button on a fix that passed all six steps writes to your repository. It adds one branch and changes nothing
  else.
- A finding shows lines of source code, read from your folder at that moment. Lines of settings and key files are never
  shown, because they can hold passwords.

## Share it with a team

Open Team and add the first account. It must be an administrator, and from then on everybody has to sign in, on this
computer too.

| Role | May |
|---|---|
| Viewer | Look at everything, and try out plans |
| Editor | Also scan, test fixes, create branches, and change assumptions, facts and saved plans |
| Administrator | Also add and remove applications and accounts |

Adding an application needs an administrator, because it makes the server read a folder. Everything that people do is under
Activity with their name, and so are refused sign-ins.

For other computers, the connection must be encrypted. There are two ways, and both need the name under which the team
opens the page:

```
atlas-server.cmd --atlas.team.hosts=atlas.example.com --server.address=0.0.0.0 --server.ssl.certificate=cert.pem --server.ssl.certificate-private-key=key.pem
```

Or leave the address alone and put a web server with a certificate in front, on the same computer. For nginx:

```nginx
location / {
    proxy_pass http://127.0.0.1:8787;
    proxy_set_header Host $http_host;
}
```

with `atlas-server.cmd --atlas.team.hosts=atlas.example.com`. Passing on the original `Host` matters: without it, the server
takes every visitor for somebody at this computer. Add the first account before you open it to others.

- Passwords need 12 characters. They are stored as PBKDF2 with 600,000 rounds. After five wrong ones, a name waits a minute between tries.
- A new role, a new password or a removed account counts from the next click. A new password also ends the open sessions and
  access tokens.
- A session ends after 12 hours without use.
- Programs use access tokens, which each person makes under Team. A token can only read and is shown once.
- If the only administrator has forgotten the password, start once with `--atlas.team.reset=true`. This removes all accounts
  and access tokens and nothing else. Start without it afterwards, and add the accounts again.
- Branches from the fix lab carry the name of the Git user on the server's computer, not of the person who pressed the button.
  The activity list has that name.
- There is no sign-in through a company directory.

An assistant can read the inventory too, and a language model can explain findings. [ai.md](ai.md) has both.

## Settings

Add them after the start command, such as `atlas-server.cmd --server.port=9000`.

| Setting | Meaning | Default |
|---|---|---|
| `server.port` | Port of the web app | 8787 |
| `atlas.home` | Where everything is kept | `.crypto-atlas` in your home folder |
| `atlas.worker.count` | Scans that can run at the same time. Each may take up to a quarter of the computer's memory | 1 |
| `atlas.team.hosts` | Names under which other computers reach the server, with commas between them | none |
| `atlas.team.reset` | Removes all accounts at the start | false |
| `atlas.ai.*` | A language model, see [ai.md](ai.md) | off |
| `spring.datasource.url` | A PostgreSQL database of your own, in place of the built-in one | none |

## Working on it

```
mvnw.cmd install
cd web
npm start
npm run e2e
```

`npm start` serves the web app on port 4200 with live reload, and passes API calls to a server on 8787. `npm run e2e`
drives the running product in Chrome: it adds the lab, scans it and visits every page, with accessibility checks in
light and dark. Set `CHROMIUM` to use another browser program. Both need Node 24; the Maven build downloads its own.

The server tests start a PostgreSQL of their own. Set `ATLAS_TEST_DATABASE` to a JDBC address to use another one.
