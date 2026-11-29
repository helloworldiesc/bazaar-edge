# Bazaar Edge

A Hypixel SkyBlock bazaar flip planner for Fabric, Minecraft 26.2. It shows what to buy and sell and which slot to click
next. It never clicks or types for you. The only command it sends is the one that opens your bazaar, when you type
`/flip` or press its key.

[Website](https://helloworldiesc.github.io/bazaar-edge/) | [Discord](https://discord.gg/UkGnsw7CV3)

Not affiliated with Hypixel or Mojang. Hypixel doesn't approve any mod: use it at your own risk.

## Install

1. In your launcher, make a Minecraft 26.2 (or 26.1.2) instance with Fabric, and add
   [Fabric API](https://modrinth.com/mod/fabric-api).
2. Download the jar for your version and put it in the instance's `mods` folder:
   [26.2](../../raw/live/bazaar-edge.jar) or [26.1.2](../../raw/live-26.1.2/bazaar-edge.jar).
3. Start the game and join SkyBlock. `/bzedge` shows help, `/flip` starts.

## Live updates

You only install it once. Every two minutes the mod checks this repo's `live` branch (one per Minecraft version), and a newer version is swapped in
while you play. Chat says "Updated live" when that happens.

This means new code from this project runs in your game automatically, so only install it if you trust the developer.

- Updates must be signed with a key that only the developer has. Anything else is refused, even from this repo.
- An update that fails to load is undone.
- Checking for updates sends nothing about you: it only downloads.
- To turn it off: settings, Orders tab, "Live updates".

Now and then a change needs a fresh download of the jar. The mod tells you in chat.

## Live flippers

See who else is flipping right now: a line in the panel, and a list with everyone's numbers in Stats, Live tab. The mod
asks once, in chat, and sends nothing until you choose:

- **My name:** others see your Minecraft name and your session's profit, coins per hour, flips, pending and minutes.
- **Anonymous:** the same numbers without your name.
- **Off:** nothing is sent.

Your items, orders and purse are never shared. The server (in `server/`) keeps the live list in memory only and drops
you 45 seconds after you stop. It doesn't show your address or keep a log. Change it any time in settings, Orders tab,
or with `/bzedge flippers`.

## Discord

Both are off until you use them:

- **Share:** in Stats, "Share session", or point at a sale in History. You see the exact post first, and it only goes out
  when you press "Post it". It shows your Minecraft name and picture, the profit, and the item or your session's numbers.
- **Leaderboard:** in Stats, Live tab, or settings, Orders tab. Adds up your profit and flips each week and for all time
  and shows them with your name. Only counts while live flippers shows your name. Leaving deletes your totals.

For these two, the server checks that the account is yours with the signed chat key Mojang gives every player. Your login
token and private key are never sent to it. It looks your current name up at playerdb.co, and Discord loads your picture
from mc-heads.net. It keeps your leaderboard totals until you leave, and when you last shared a win for a day or two.
Profit is what the mod reports, so it can't be proven.

## Supporting

Every feature is free. Tips on Ko-fi get you a star on the leaderboard and shared wins, the Supporter role, and your name
on the website if the tip is public. Write `MC: YourName` in the message. From Ko-fi the server keeps only that name and
whether the tip was public: no email, real name or amount. Ask in the Discord to have it removed.

## Developing

- `gradlew build` builds the mod into `build/libs`.
- `gradlew deployCore` swaps a new core into your own running game (set `deploy_dir` in `~/.gradle/gradle.properties`).
- Add `-Pmc=26.1.2` to build, sign or publish the 26.1.2 version. It's the same source with a few lines swapped by rules
  in `build.gradle`, and players on it get updates from the `live-26.1.2` branch.
- `gradlew publishLive` pushes the source, then signs the build and sends it to every player. It needs the signing key
  in `~/.bazaaredge/update-key`.
- Raise `API` in `Loader.java` when anything under `src/main` changes in a way the core depends on. Players with an
  older jar are then asked to download the new one instead of getting a core that doesn't fit.
