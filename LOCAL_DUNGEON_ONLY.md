# Local dungeon-only realm (this fork)

This fork builds a server-only Android app for the `anilla-wotlk` client. It keeps
AzerothDroid's MariaDB + authserver + worldserver foreground-service model and adds
`mod-dungeon-clear`. The intended companion client is on the same phone and points at
`127.0.0.1:3724`.

## What changed from upstream AzerothDroid

- `tools/azerothcore.lock.json` pins
  `jrad7/mod-dungeon-clear` at `4c352476f310ec3f0af1be65414ac012ff41fd91`.
- `tools/build_azerothcore.py` stages the module's
  `conf/mod_dungeon_clear.conf.dist`, tolerates modules without `data/sql`, and has
  host-tool fixes for a Windows build (`.exe` lookup and a tiny `mysql_config`
  helper). It also accepts source trees materialized from codeload tarballs.
- `tools/materialize_source.py` unpacks an exact GitHub commit into a local git
  repository for slow/unreliable networks; the patch series still applies.
- `tools/termux.py` can use a `TERMUX_MIRROR` (for example a university mirror) and
  falls back to the canonical Termux repository for packages missing from a mirror.
- `WorldServer.kt` copies `mod_dungeon_clear.conf.dist` into the runtime config dir.
- `PlayerbotsConfig.MODEST` is now dungeon-only:
  - `Playerbots.RandomBotAutologin = 0`
  - `Playerbots.MinRandomBots = 0`, `Playerbots.MaxRandomBots = 0`
  - `Playerbots.AddClassAccountPoolSize = 3` (up to 30 class bots)
  - `Playerbots.AddClassCommand = 1`
  - random-bot guilds/BG/LFG are off
- `tools/stage_licenses.py` ships the module's AGPL notice.

The stock database is the one AzerothDroid's setup imports. No月下335 database or
custom C++ is used. `mod-dungeon-clear` has no SQL; the app's normal SQL updater
still creates the fresh stock databases on first start. The yuexia335 Lua scripts
`super_hearthstone.lua` and `BuffNPC.lua` are bundled in `tools/lua_scripts` and
run on the pinned `mod-ale` Lua engine; their one custom creature (50001) is added
by a pending world SQL update.

## Building (Windows host)

Requirements: Python 3.12, Git, JDK 17, Android SDK with platform **37.0** (preview channel)
and NDK 28, Rust toolchain (for the `mysql_config` helper), and the NDK CMake/Ninja.
The 2026 AndroidX Compose/core dependency set requires compileSdk 37; the app still targets
API 36.

```powershell
$env:ANDROID_HOME = "D:\DevTools\android\sdk"
$env:ANDROID_NDK_HOME = "D:\DevTools\android\sdk\ndk\28.2.13676358"
$env:TERMUX_MIRROR = "https://mirrors.qlu.edu.cn/termux/apt/termux-main/"

cd D:\anilla\AzerothDroid

# 1) Android MariaDB runtime (Termux prebuilt arm64 packages)
python tools\stage_mariadb.py

# 2) Materialize exact core/module commits if a network clone is unreliable.
#    (Only needed when native\src\azerothcore has no .pinned-source-commit.)
python tools\materialize_source.py mod-playerbots/azerothcore-wotlk 93333d6a9eb00fdf0179adde30da3c17618207d6 native\src\azerothcore --archive D:\anilla\ac-source.tar.gz
python tools\materialize_source.py mod-playerbots/mod-playerbots 05a1f6fceb8a32aa879b13f5f48934c6e46a774c native\src\azerothcore\modules\mod-playerbots --archive D:\anilla\mod-playerbots.tar.gz
python tools\materialize_source.py azerothcore/mod-autobalance 1d707cb61a0962ab01e4123681e2d3b66cc558a2 native\src\azerothcore\modules\mod-autobalance --archive D:\anilla\mod-autobalance.tar.gz
python tools\materialize_source.py ZhengPeiRu21/mod-individual-progression 4933d455d2f611eed50c74c68c78832df4ed37a3 native\src\azerothcore\modules\mod-individual-progression --archive D:\anilla\mod-individual-progression.tar.gz
python tools\materialize_source.py jrad7/mod-dungeon-clear 4c352476f310ec3f0af1be65414ac012ff41fd91 native\src\azerothcore\modules\mod-dungeon-clear --archive D:\anilla\mod-dungeon-clear.tar.gz

# 3) Cross-compile authserver + worldserver + modules and stage libs/assets.
python tools\build_azerothcore.py

# 4) Build the server-only APK.
.\gradlew.bat :app:assembleDebug
```

The resulting APK is `app\build\outputs\apk\debug\app-debug.apk`. The app is
`com.lscardinali.azerothdroid` and can be installed next to
`com.anilla.wotlk`.

## Using it on one phone

1. Install the server APK. Open it, download/install the fresh AzerothCore client
   data, then start the realm and create an account.
2. In the patched anilla client set the server address to `127.0.0.1:3724`.
3. In game, form the party from the AddClass pool, for example:

   ```
   .playerbots bot addclass warrior
   .playerbots bot addclass priest
   .playerbots bot addclass mage
   .playerbots bot addclass hunter
   .playerbots bot addclass rogue
   ```

   The bots are leveled/geared AddClass bots, not world random bots. Check the
   tank's role/spec (`/w <bot> talents spec list`, then `talents spec protection`
   or the class-appropriate tank spec) before starting dungeon-clear.
4. Enter a dungeon with the group and run `.dc on` (or use
   `mod-dungeon-clear-addon`). `.dc status`, `.dc bosses`, `.dc pause`, `.dc off`
   are available.

The server config also sets `Warden.Enabled = 0` and no Ollama/AI chat. The app
downloads enUS client data, but DB-backed zhCN names and quest text are enabled
through `Locales.Load = 1`; replace the data with 月下335's zhCN `data` and set
`DBC.Locale = 4` only if server DBC-keyed strings also need Chinese.

## Language

The server app UI is localized to Simplified Chinese
(`app/src/main/res/values/strings.xml` and the Compose strings in
`app/src/main/java/.../ui/`, setup, and realm services).

Game-side quest/NPC localization uses the stock AzerothCore world database:
its bundled locale tables already contain the official zhCN data (about 9,459
quests and 23,953 creatures). The server app sets `Locales.Load=1`, and the
authserver records the zhCN client's locale on the account, so the client sees
Chinese quest text and NPC names. This does not require importing yuexia335's
database; the yuexia database is the same AzerothCore localization plus its own
custom content. Server logs and DBC-keyed strings whose data pack is enUS remain
English.

## Super Hearthstone (Lua)

The yuexia335 Super Hearthstone is the standard item 6948 bound to the Eluna/ALE
Lua script `super_hearthstone.lua`, plus the `BuffNPC.lua` companion script
(NPC 50001) for flasks, food and raid buffs. Both scripts are loaded from the
app's `lua_scripts` asset directory; the worldserver config sets
`ALE.Enabled = 1` and an absolute `ALE.ScriptPath`. The client still uses the
ordinary Hearthstone item, so no client update is needed.

The custom NPC 50001 row is shipped as
`tools/sql_updates/2026_12_24_00_super_hearthstone.sql` and injected into the
SQL zip as a pending world update, so both fresh and existing databases get it
on the next worldserver start. `mod-ale` is pinned to `84b85cc55980...`, the last
version compatible with the pinned AzerothCore commit (newer ALE requires the
newer `SpellHistory` API). `native/patches/mod-ale/` carries the build fix for
Lua's `-Werror` flag rewriting.



AzerothCore/playerbots/dungeon-clear and AzerothDroid are GPL/AGPL family
projects; this fork follows their notices. Do not ship Blizzard game data in the
APK. Personal use is unaffected, public APKs must provide the corresponding
source and notices.
