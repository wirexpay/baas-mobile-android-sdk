# Wirex Mobile SDK — Android example

A native Android app (Kotlin, View-based) that exercises **every surface** of the SDK — card
**Reveal**, card **Collect**, the **3-D Secure** step-up, **Wallet** top-up (Apple Pay / Google
Pay), **Trade** and **Crypto**. One Maven artifact, `com.wirexapp.baas:mobile-sdk`, carries every surface.

## Install & run

```sh
./gradlew :app:installDebug      # build + install on a running device/emulator
# or open the folder in Android Studio and Run
```

The app depends on the published coordinate `com.wirexapp.baas:mobile-sdk:0.4.7`
(`app/build.gradle.kts`), resolved from Maven Central.

## Configure at runtime

Nothing is compiled in. The **Config** screen is a per-field editor over `LiveConfig`, the single store
every surface reads live — type a value and the next call picks it up, no rebuild. It holds:

- the **environment** (`test` / `production`), a name the SDK maps onto the hosts it ships with;
- integration parameters — chain id, company id, user email, user wallet, card id, cardholder name;
- secrets (bearer, step-up action token, the Trade and Crypto screens' owner key), held in memory only and never
  persisted or logged.

The Wallet surface takes the same environment name from the Config screen.

### Where the values come from

Two sources fill the config, and the Config screen wins:

| Source | Notes |
|---|---|
| The Config screen, typed or pasted | `ownerKey` stays in memory only |
| A `wirexqa://seed?d=…` link | Refuses a link that carries `ownerKey`. A value typed on the Config screen wins over the link's |

`Reset all` clears what the Config screen and seed links set. Clearing a typed field brings back the seed
link's value, if a link set one.

## The Trade screen

The screen runs a stock or coin trade against a real environment. It needs `environment`, `chainId`,
`companyId` and `ownerKey`, a test user's key exported from the company's web app. A pasted `bearer` can take
the place of `companyId` and `ownerKey` for the reads.

- The screen signs with `ownerKey` in `TestSigner.kt`, the one file that holds a key. It is for testing
  only: a real host asks the user's own wallet to sign.
- The bearer comes from the key, through `POST /api/v1/user/authorize` in wallet-signature mode. A
  pasted `bearer` wins over the login. The login goes to `baasApiUrl`, which must be set. The field is
  the host only: the login adds `/api`.
- On `production` the screen refuses a trade worth more than 10 USD. On Arc the SDK reads Circle's fee again when
  it funds a buy, up to 5 USDC, so the cap counts that largest fee: a production buy on Arc is at most 5 USD.
- A change on the Config screen builds a new `WirexTrade` and `WirexCrypto`. A call that still runs keeps the
  bearer, the host and the key it started with.

With a pasted `bearer` and no `ownerKey`, the Trade and Crypto screens read only. They read the account, the
catalog, a quote, the open orders, the balances, the pending sends and the deposit addresses. The example refuses
the set-up, `Execute`, `Send` and `Resume` before it asks the SDK. It takes the owner's address and the chain from
the bearer's claims, so `chainId` can stay empty. It never shows the token.

`Read account` also draws the investment account as bars of USD value: each holding, largest first, then the cash.

`Load catalog` also shows each symbol's price in USD and its 24-hour change, with a filter for stocks and coins. A
tap on a symbol fills the quote and draws its daily closes over 30 days under its row. These numbers do not come
from the SDK. They come from the BaaS API, with the same bearer: `GET /api/v1/rates` for Wirex's price (one
`tickers` per symbol), `GET /api/v1/config/tokens` on Base for the asset each token follows (ABTC follows BTC), and
`/api/v1/markets/...` for the change and the closes. The markets route answers in CoinMarketCap's format and
refuses more than 100 symbols at a time, so the example asks for 50 at a time. A stable
derivative (ANZD follows NZD) has a price but no change or chart. A failed read shows `prices: …` above the list
and leaves the symbols.

## The Crypto screen

The screen sends from the main account and gets deposit addresses, against a real environment. It takes the same
config, key and bearer as the Trade screen.

- **Balances**: `Read balances`.
- **Send**: network, token, recipient and amount, then `Get quote`, which shows the rail, the fee and what
  arrives. `Send` shows each step. `Check delivery` reads a send to another network.
- **Pending**: `Load pending`, with a `Resume` per row.
- **Deposit**: a family, then `Get deposit address`, which shows the address, its networks, tokens and limits.
- The screen holds its quotes in memory only. A pending row carries no `sendId`, so `Resume` finds the row's quote by
  its `requestHash`. After a restart a row has no quote: it shows "no quote held for this send", and its `Resume`
  stays off.
- On `production` the screen refuses a send worth more than 10 USD. It checks the typed amount, then what leaves at
  `Send` and `Resume`, read against fresh balances. USDC, USDT and WUSD count at face value, EURC and WEUR at
  1.25 USD each, and any other token is refused.

## The surfaces

The app opens on a list of its screens in three groups: Setup, Cards, and Trade and Crypto. A tap on a
row opens that screen, and Up or Back returns to the list. Each screen is built once and keeps its state
until the app quits. `-e screen <name>` opens one screen at launch, above the list.

| Screen | What it shows |
|---|---|
| **Config** | a per-field editor for the environment, integration parameters and secrets, shared by every surface |
| **Reveal** | the cardholder's own PAN / expiry / CVV / PIN in sealed native views |
| **Collect** | a sealed form that tokenizes an external funding card at the acquirer |
| **3DS** | paste a top-up orchestrator URL → the issuer challenge, and the outcome |
| **Wallet** | the hosted Apple Pay / Google Pay checkout (paste a provider block, build a quote — legacy tokenise flow) |
| **Appearance** | restyle every sealed surface at once — presets or a pasted token document |
| **Trade** | Account, Catalog, Quote, Trade and Open orders: a stock or coin trade end to end |
| **Crypto** | Balances, Send, Pending and Deposit: a send to an address and a deposit address |

The field contract is the same across the React Native / iOS / Flutter examples — see
`../PARTNER-CONFIG.md`.

> Most emulators have no Google Pay, so the Wallet availability probe answers unavailable there — the
> real answer; a Pay sheet needs a device with Google Pay set up. The checkout still arms.
