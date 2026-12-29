# Spring React Storefront

![Browsing, filtering, adding to a cart and sorting, running locally](docs/demo.gif)

*Recorded against the local stack: filter, add two items, server-computed totals, sort and search. [Full quality mp4](docs/demo.mp4).*

E-commerce catalogue and cart as a backend-for-frontend: React 19 over a Spring Boot 4 API, with HLS product video and an age check for restricted items.

The React front end owns the interface. The Spring Boot API shapes payloads specifically for it.

**Run it locally.** The API ran on Render's free tier until Render suspended that service. The demo is the recording above plus the local stack below. Everything below runs locally, with one Docker command for the database.

The catalogue is the seed data that Flyway loads on boot.

## What it does

You browse a catalogue with category filters, name search, whitelisted sorting and pagination. You add a product to a cart that reserves stock transactionally, step quantities up and down and watch server-computed totals update. Some products carry a video, and an 18+ product asks for an age check before it plays or can be bought.

## Stack

| Layer | Choice |
|---|---|
| Front end | React 19, TypeScript, Vite, Tailwind CSS 4, TanStack Router and Query |
| API | Java 21, Spring Boot 4.2, Spring MVC, Spring Data JPA, Bean Validation |
| Database | PostgreSQL 17, schema owned by Flyway |
| Video | HLS from FFmpeg, played with hls.js |
| Age check | AgeVerif OAuth2, verified server side |
| Tests | JUnit 5 with Testcontainers, MockMvc, Vitest with React Testing Library, Playwright |
| Local infra | Docker Compose |

## Running it

```bash
# 1. Postgres
cd api && docker compose up -d

# 2. Test video, needs FFmpeg
node scripts/make-test-video.mjs

# 3. API on :8080 (Flyway migrates and seeds on boot)
./mvnw spring-boot:run

# 4. Front end on :5173, proxying /api to :8080
cd ../web && npm install && npm run dev
```

## Product video

![The video dialog playing the test stream, with start-up time, stalls and picture size under it](docs/video.png)

`api/scripts/make-test-video.mjs` renders FFmpeg's test pattern into two renditions (360p and 720p) with a master playlist and a keyframe at every segment boundary. The API serves the playlists and segments, and [hls.js](web/src/components/VideoPlayer.tsx) plays them, falling back to the browser's own HLS support where Media Source Extensions are missing. The player is loaded only when a video is opened, does not fetch a rendition larger than it can show, retries fatal network and media errors a set number of times, and shows what the viewer feels: start-up time, stalls, time stalled and picture size.

Segment length was the thing that moved start-up. In Edge, throttled to 2 Mbit/s with 100 ms of delay, the median of five runs was:

| Segments | Median start-up | Stalls |
|---|---|---|
| 6 s | 3.3 s | 0 |
| 2 s | 1.4 s | 0 |

Start-up is timed from opening the player to the first playing frame. Repeat it with `node scripts/measure-playback.mjs --kbps 2000 --latency 100 --runs 5` from `web/`, regenerating the video with `--segment 6` in between.

The open stream is also published on Cloudflare's CDN, at `https://storefront-hls-demo.pages.dev/master.m3u8`, with cross-origin access and a one hour cache header on the segments, and hls.js plays it from there. The generator writes those headers, and `npx wrangler pages deploy media/aud-1001 --project-name=<name>` from `api/` publishes it. Restricted video stays behind the API, since a public CDN address would skip the age check.

## Age check

<img src="docs/age-gate.png" alt="An 18+ product asking for the age check on a phone" width="300">

A product with a `min_age` is locked on the server. Its playlists, every segment and the add-to-cart call answer `403 AGE_VERIFICATION_REQUIRED` until the browser holds a valid age session.

The flow is [AgeVerif's OAuth2 flow](https://docs.ageverif.com/oauth2.html). The button opens a window, the API redirects to AgeVerif with a one-time `state`, and the callback checks that state, exchanges the code with the client secret and reads the verification. The API then sets its own HMAC-signed, HttpOnly cookie that expires when AgeVerif's verification does. A state mismatch, a cancelled check, a reused code, an expired verification or an AgeVerif error all leave the item locked. Restricted video is sent `no-store`, so no shared cache keeps it.

It is tested against a local stand-in server ([AgeVerifStandIn](api/src/test/java/dev/dacruz/storefront/age/AgeVerifStandIn.java)) in the test suite, and was run in a browser against AgeVerif's test environment with its mock challenge, both passing and failing the check.

With an AgeVerif account, set `AGEVERIF_CLIENT_ID`, `AGEVERIF_CLIENT_SECRET` and `AGEVERIF_REDIRECT_URI`. Without one, run the stand-in and point the API at it:

```bash
cd api && ./mvnw test-compile
java -cp target/test-classes dev.dacruz.storefront.age.AgeVerifStandIn 9911
# in the API's shell
export AGEVERIF_CLIENT_ID=standin-client AGEVERIF_CLIENT_SECRET=standin-secret
export AGEVERIF_AUTHORIZE_URL=http://127.0.0.1:9911/v1/oauth2/checker
export AGEVERIF_TOKEN_URL=http://127.0.0.1:9911/v1/oauth2/token
export AGEVERIF_RESOURCES_URL=http://127.0.0.1:9911/v1/oauth2/resources
./mvnw spring-boot:run
```

Set `AGE_COOKIE_SECRET` (32 characters or more) so sessions survive a restart. A front end on another site also needs `AGE_RETURN_URL`, `AGE_COOKIE_SECURE=true` and `AGE_COOKIE_SAME_SITE=None`.

## Verification

Everything below was run, not asserted.

```bash
cd api && ./mvnw test     # 56 passed, against a real Postgres container
cd web && npm test        # 55 passed
cd web && npm run build   # typecheck plus production build
cd web && node scripts/mutate-router.mjs   # 14 of 14 deliberate breaks of the address rules turn a test red
```

The catalogue's category, sort, search text and page live in the address through a TanStack Router route (`web/src/router.tsx`). One validator (`web/src/lib/catalogue.ts`) reads the address, so an unknown category or sort, a negative or fractional page and a 200 character search all fall back to the defaults before they reach the API; default values are left out of the URL, a change to a filter returns to the first page in the same navigation, and typing replaces the history entry instead of adding one. These 13 tests run in jsdom with a memory history and a mocked API module. The Playwright pass below was run before this change and has not been repeated since. [Output of the breaks](docs/mutation-router.txt).

A Playwright pass drives the real UI against the real API and checks 14 things.
It checks that no control escapes a 390px viewport. It also checks that the page never
scrolls horizontally.

## Design decisions worth explaining

**Money is an integer count of minor units, never a float.** `priceCents` crosses
the wire as a `long`. The front end formats it without ever doing arithmetic
on it. Totals, tax and shipping are all computed server side. A cart total and
a checkout total have no way to disagree.

**Cart lines capture the price at add-to-cart time.** `cart_item.unit_price_cents`
is written when the line is created. A later catalogue price change cannot
silently re-price a cart a shopper is already looking at.

**The oversell rule lives on the entity.** `Product.reserve(int)` refuses to take
more than `stockQty`. No service, controller or future caller can oversell by
assigning the field directly. The database carries a matching
`check (stock_qty >= 0)` as the backstop. `@Version` gives optimistic locking,
so two concurrent checkouts cannot both decrement the same row.

**List and detail payloads differ on purpose.** `ProductSummary` has no
`description` component at all. The card grid cannot ship long text it will
never render. `ProductDetail` adds it. A test asserts the record component is
absent rather than trusting a comment.

**Flyway owns the schema and JPA only validates it.** With `ddl-auto=validate`, a
drift between mapping and migration fails at boot instead of at 3am. It earned
its place immediately. It caught `char(3)` in SQL against `varchar(3)` in the
entity on the first run.

**One error envelope.** Every failure returns `{code, message, fieldErrors,
timestamp}`. The UI branches on `code` and has exactly one thing to render.
Out of stock is a `409`. An unknown sku is a `404`. A bad quantity is a `400`
with the offending field named.

**Validation is duplicated deliberately.** The React form and the
`AddItemRequest` record enforce the same 1..20 rule. A form is a
convenience and not a boundary.

## The N+1 query, and how it is held down

`Product.category` is `LAZY`. Reading `categorySlug` while mapping a page of
products would fire one extra `SELECT` per distinct category. The
repository query carries `@EntityGraph(attributePaths = "category")`, which makes it a
single join. `NoNPlusOneQueryIT` counts the statements Hibernate actually
issued rather than trusting the annotation.

That test is mutation-proven. Deleting the `@EntityGraph` takes the count from 2
to 6 and the test fails. The shape of the bug is the reason this needs a counting
test at all. It scales with **distinct categories**, not row count. The endpoint returns byte-identical JSON either way. It stays
fast on a seven-row seed and gets slower forever on a real catalogue.

## Interface decisions, and where they came from

The grid and the cart summary were built against real storefronts rather than
guesswork. Product tiles were measured off a live Shopify grid. They are `<li>`
elements inside a real list, carrying no ARIA roles, with the name above an
attribute row and the price sharing the bottom row with the action. The order
summary was read off a real checkout driven with an actual line item.

Two findings changed the build:

- **Every tile shows the same attributes.** Category and stock always render. They
  say `None` rather than disappearing, because tiles that differ from one product
  to the next make products hard to compare. Baymard's product list research
  covers this, and I did not copy any of its figures here.
- **Summary rows never disappear.** The reference kept a Shipping row visible with
  "Enter shipping address" where the number would go. A row that vanishes reads
  worse than one admitting it does not know yet. Surprise shipping or tax is
  a common reason for abandoning a checkout. Here an empty cart still shows all
  four rows at zero.

Stepping a quantity to zero removes the line. That is the documented affordance
rather than hiding removal behind a separate control.

## Layout

```
api/   Spring Boot service, Flyway migrations, Docker Compose for Postgres
web/   Vite React front end
```

## Deployment

The API was deployed on Render as a multi-stage Docker image (Maven builder, JRE
runtime, non-root user) against a managed PostgreSQL 17. Flyway migrated and
seeded on first boot. It is offline now, as described at the top, because the free
database expired. The front end is on Vercel and takes the API origin from
`VITE_API_BASE`. It falls back to same-origin, so local development goes through
the Vite proxy and issues no preflight.

CORS is locked to the single front-end origin and verified in both directions.
The real origin receives `access-control-allow-origin`. An unknown origin gets a
`403`. The database had no external IP allowlist, so it was reachable only from
inside the platform.

Two things worth recording, because both passed locally and failed once deployed:

- **Changing an environment variable on Render does not restart the service.** The
  new CORS origin sat unused and preflights kept returning 403 until a deploy was
  triggered. That failure looks exactly like a code fault and is not one.
- **Fixed `waitForTimeout` sleeps encode localhost latency as an assumption.** The
  browser suite passed locally and failed against the deployed instance. The
  mutation was fine but slower than the guess. Polling the actual condition fixed
  it, and the suite then passed 14/14 against the live site.
