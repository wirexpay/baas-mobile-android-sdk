# Changelog

## 0.4.7

The first public release of the 0.4 line: Trade and Crypto, and the wallet top-up takes the user's chain.

- Trade: `WirexTrade.create(environment, chainId, tokenProvider, signer)` buys and sells stocks and coins from the user's main account on Base or Arc, through the investment account on Base. Members: `account`, `setUpAccount`, `catalog`, `quote`, `execute`, `openOrders` and `resume`. The host's `WirexTradeSigner` signs; the SDK holds no key and keeps nothing on disk. A failure is a `WirexTradeError` with a reason name.
- Crypto: `WirexCrypto.create(environment, chainId, tokenProvider, signer)` sends from the user's main account on Base or Arc, on its own chain or to another network by CCTP, rhino.fi or Across, and makes deposit addresses. Members: `balances`, `quoteSend`, `send`, `resumeSend`, `sendStatus`, `pendingSends` and `depositAddress`. It takes the same signer and token provider as `WirexTrade`. A failure is a `WirexCryptoError` with a reason name.
- Example: a Crypto screen with the panels Balances, Send, Pending and Deposit. It holds its quotes in memory only, and refuses a production send worth more than 10 USD.
- Example: a Trade screen with the panels Account, Catalog, Quote, Trade and Open orders. It signs with a test user's key held in memory only, and refuses a production trade worth more than 10 USD.
- Example: a value typed on the Config screen wins over a seed link's. A seed link that carries `ownerKey` is refused.
- Example: the app opens on a list of its screens instead of a tab bar, which no longer fits eight screens. A screen keeps its state after a return to the list.
- Example: the Trade screen's catalog shows each symbol's price and 24-hour change, with a filter for stocks and coins, and a tap draws a 30-day chart under the row. The numbers come from the BaaS API with the same bearer, not from the SDK: the price from `/api/v1/rates`, the change and the closes from the markets route, at most 50 symbols a request.
- Example: the holdings chart says "no USD value for the holding" when the SDK gives a holding no value, instead of "no holdings".
- Example: the diagnostic log writes the whole error line of a failed call (reason, step, route and HTTP status), as the screen shows it.
- Trade: `catalog()` lists the stocks and the coins the swap route trades. It leaves out `Synthetic` tokens, the `DerivativeStable` and `DerivativeVolatile` types, the chain's USDC, and OUSD and OEUR. A quote for a symbol the catalog does not list fails with `unknown_symbol` before any request.
- Wallet: `WirexWalletCheckoutAuth.chainId` and `WirexWalletLaunchParams.chainId` take the user's chain. The page sends it as the `X-Chain-Id` of the top-up, in place of the chain of the company that the client id names. A value that is not a positive whole number of at most 12 digits throws `IllegalArgumentException`. A re-arm whose auth names no chain keeps the current chain. The constructors without `chainId` stay, so code built against 0.3.x keeps working.
- Collect: `FLAG_SECURE` comes off the window when the form leaves it, and a form whose rows the host placed itself flags the window too.
- Collect: an expiry that arrives whole (autofill, a paste) is read as a date, so `12/2030` no longer becomes `12/20`.
- Example: the Trade login and the Wallet "Fetch estimate" helper use the BaaS API URL of the Config screen, and name no host of their own. An empty field is reported.
- Example: the Wallet screen has a chainId field, filled from Config's Chain ID. The Config screen trims the spaces and line breaks around a pasted value.
- Example: the example depends on `com.wirexapp.baas:mobile-sdk:0.4.7` from Maven Central.

## 0.3.16

- Version aligned with the other mobile SDKs. No Android code change.

## 0.3.15
- 3-D Secure: `dangerouslyDisableScreenProtection` on `WirexThreeDS`, the same switch Reveal and Collect have. Set, no `FLAG_SECURE` is applied while a challenge is on screen, so automated UI tests and device clouds can see the issuer's page. Off by default; never ship a build with it set.

## 0.3.14
- Reveal: honour `dangerouslyDisableScreenProtection` for a row that is attached before its session is bound. A declarative host (a Flutter platform view, or a placeholder row shown before the session loads) attaches the view with no session, so it secured the window by default; binding a session that disabled protection now drops that flag instead of leaving the window `FLAG_SECURE`.
- Reveal: a card field redacts its own `toString()` / debug output, so a value cannot leak through a logging interceptor or a debugger's variable pane. Matches the iOS `RevealPresentation`.

## 0.3.13

Reveal
- A row masked when the app leaves the foreground keeps your reveal request and draws again on return, as long as the session still holds the value. Past the session's 120 s lifetime the row stays masked until you load again.
- A hidden segmented field (PIN) shows the masked placeholder's glyph in every cell instead of empty boxes.
- Segmented cells (PIN) are `controlMinHeight` tall and share the row's width equally, the same geometry as on iOS.
- Card entry no longer leaks through a screen capture of the hosting window; the reveal copy button is drawn and sized correctly.
- Reveal: PIN cells fill the row at `controlMinHeight` height in a host box of exactly that height: a blank label collapses and a field without a copy control gives the copy slot to the value.
- Reveal: new string `maskedSegmentGlyph`, drawn in every PIN cell while masked (default `*`; pass `•` for dots).

## 0.3.7

- 3-D Secure: presents the card issuer's authentication page a top-up asks for and reports the outcome.
- Wallet top-up: token mode. The checkout can execute the top-up itself and report executing / executed / failed instead of handing back a token. Standalone launch helpers build the checkout URL and parse the return link for hosts that open the checkout in a browser tab; the return link is matched at a path boundary.
- Privacy manifests ship with the iOS artifacts.

## 0.3.1

First public release.

- Card reveal: shows a cardholder their own card number, expiry, CVV and PIN inside the host app.
- Card collect: takes a card the user is entering and returns a token.
- Wallet top-up: hosts the Wirex checkout with Google Pay.
- One environment model for every surface: `production` and `test`, selected with `testMode`.
