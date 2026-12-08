# LeeesVelocityQueue

A lightweight and performant **2b2t-style queue plugin for [Velocity](https://velocitypowered.com/)**.  
Designed for large servers with high traffic, **LeeesVelocityQueue** keeps player logins orderly, with a priority queue, admin bypass, full translations and a simple configuration. It powers the queue on **8b8t.me**.

---

## 🚀 Features

- ✅ **2b2t-style queue** with a separate **priority queue** for ranked players
- 🧑‍💼 **Admin bypass** to skip the queue entirely
- 🌍 **31 languages**: each player automatically sees their Minecraft client's language (Arabic, Bengali, Bulgarian, Chinese (Simplified and Traditional), Czech, Dutch, English, Filipino, French, German, Hebrew, Hindi, Hungarian, Indonesian, Italian, Japanese, Korean, Lithuanian, Malay, Persian, Polish, Portuguese, Romanian, Russian, Spanish, Thai, Turkish, Ukrainian, Urdu and Vietnamese)
- 📍 **Queue position** in chat, above the hotbar and as a title, each switchable on or off
- 📋 **Custom queue tab list** with position, **estimated wait time** and separate footers for priority and regular players, shown the moment a player is queued
- ⏸️ **Outage handling**: if the main server goes down, everyone keeps their place, the queue pauses with a notice and resumes automatically when it's back
- 🔁 **Crash and restart recovery**: players kicked from the main server (shutdowns, crashes) are put back in the queue instead of disconnected
- 🚦 **Controlled transfers**: a set number of players moved per second, so the main server isn't flooded when slots open
- 🖥️ **Server list hover info** with priority, regular and total queue sizes
- 🔧 Simple configuration and hot reload with `/lvq reload`

---

## 📦 Permissions

| Permission        | Description                                  |
|-------------------|----------------------------------------------|
| `lvq.priority`    | Join the priority queue                      |
| `lvq.bypass`      | Skip the queue entirely                      |
| `lvq.admin`       | Queue management and `/lvq reload`           |

---

## 💬 Commands

| Command         | Description                               |
|-----------------|-------------------------------------------|
| `/lvq reload`   | Reload the config and language files      |
| `/lvq version`  | Show the plugin version                   |

---

## 📋 Requirements

- Velocity 3.4 or newer
- Java 21

---

## 📁 Installation

1. Download the latest jar from [Releases](https://github.com/XeraPlugins/LeeesVelocityQueue/releases) (also in [`RELEASEJAR/`](RELEASEJAR)).
2. Place the jar in your **Velocity plugins folder**.
3. Restart your proxy server.
4. In `plugins/leeesvelocityqueue/config.yml`, set `queue-server` and `main-server` to the server names from your `velocity.toml`, and `main-server-slots` to your player limit.
5. Run `/lvq reload`.

---

## 📃 Configuration

A sample configuration file is generated on first run.  
`config.yml` holds the queue settings (servers, slots, transfers per second, outage behaviour) and turns each message display on or off.

### Languages

All player-facing text (queue position, "8b8t is full", the server-down notice, "Connecting to 8b8t..."
and the queue tab list) is in `Localization/<language>.yml` in the plugin folder, in the same 31 languages
as 8b8tCore: `ar`, `bn`, `cs`, `de`, `en`, `es`, `fa`, `fil`, `fr`, `he`, `hi`, `id`, `it`, `ja`, `ko`, `ms`, `nl`,
`pl`, `pt`, `ru`, `th`, `tr`, `uk`, `ur`, `vi`, `zh` (Simplified) and `zh_tw` (Traditional, used for players in
Taiwan, Hong Kong and Macau). Each player sees the file for their Minecraft client language, and any other
language falls back to `en.yml`.
Text supports `&` colour codes and `&#RRGGBB` hex colours.
Missing files are created on start-up; edits are picked up by `/lvq reload`. A message left out of an edited
file falls back to the built-in text, and setting a message to `""` hides it.

> Upgrading from 1.3.x? The old `messages` text and `tablist` entries in `config.yml` are no longer used.
> Copy any custom wording into `Localization/en.yml`.

### Main server outages

The main server is checked every second (with a three-second ping timeout). While it is
unreachable, players keep their normal or priority queue positions and nobody is sent over
until it responds again. The tab list, title and hotbar keep showing the normal queue
information, and each periodic chat position message is followed by
`server-down` from the language files ("8b8t is down. The queue is temporarily paused").
Set it to `""` to turn it off.

---

## 🛠️ Building

Clone the repository and run:

```bash
mvn clean package
```

The final jar will be located in the `target/` directory. Every push is built and tested by GitHub Actions,
and builds of `master` are published to the `latest` release and a release for the version.

---

## 🤝 Contributions

Pull requests are welcome!  
Feel free to fork the project and submit improvements or fixes.

---

## 📜 License

MIT License — feel free to use, modify, and share.
