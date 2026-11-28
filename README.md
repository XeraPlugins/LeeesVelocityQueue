# LeeesVelocityQueue

A lightweight and performant **2b2t-style queue plugin for [Velocity](https://velocitypowered.com/)**.  
Designed for large servers with high traffic, **LeeesVelocityQueue** ensures orderly player login with support for priority, admin bypass, and a simple configuration.

---

## 🚀 Features

- ✅ **Join queue** system with customizable priorities  
- ⚙️ **Permission-based** access and control  
- 🧑‍💼 Admin bypass and management support  
- 🔧 Simple configuration and easy setup  
- 💨 Fast, efficient, and tailored for 2b2t-style servers
- ⏸️ Automatically pause transfers while the main server is down and resume when it recovers

---

## 📦 Permissions

| Permission        | Description                            |
|-------------------|----------------------------------------|
| `lvq.bypass`      | Skip the queue entirely                |
| `lvq.admin`       | Allows queue management actions        |
| `lvq.priority`    | Grants access to the priority queue    |

---

## 🛠️ Building

Clone the repository and run:

```bash
mvn clean package
```

The final JAR will be located in the `target/` directory.

---

## 📁 Installation

1. Download the latest build.
2. Place the JAR in your **Velocity plugins folder**.
3. Restart your proxy server.
4. Configure `config.yml` as needed.

---

## 📃 Configuration

A sample configuration file will be generated on first run.  
You can customize queue messages, priority levels, and more.

The main server is checked every second (with a three-second ping timeout). While
it is unreachable, players wait on the queue server and keep their normal or
priority queue positions. Transfers, including bypass transfers, wait until it
responds again. A full but reachable server still uses the normal full-server
message. Bypass players resume without waiting for a free slot once it is online.

While the main server has free slots, up to `transfers-per-second` players (default `3`)
are moved from the queue each second, priority players first. A player who cannot join
(for example because they are banned or whitelisted out) waits out a short retry delay
while the players behind them keep moving, and after five failed attempts goes to the
back of the queue. The `%wait%` tab list placeholder is estimated from how quickly
players actually left the queue over the last 15 minutes. `custom-query.enable` turns
the server-list hover text on or off.

If the main server shuts down or crashes, players on it are added to the queue (keeping
priority status) and sent to the queue server instead of being disconnected
(`requeue-on-main-kick`). If it stops responding but players are still attached to it, they
are moved after `main-down-move-delay-seconds` (default `10`) when `queue-on-main-down` is
on. Bypass players are moved too but not queued, and go back as soon as it is online.

When a player is moved to the main server, the `messages.queue-end` message ("Connecting
to 8b8t...") is sent in chat and, by default, also shown as a title and above the hotbar.
Turn those off with `messages.queue-end-title-enabled` and `messages.queue-end-hotbar-enabled`.

Customize `messages.server-down` and `tablist.server-down-header` for the outage
message. During an outage, enabled queue chat and hotbar messages also show the
server-down message. The separate on-screen title uses `messages.server-down-title`
(default: `&c8b8t is down.`) and `messages.server-down-title-enabled` (default: `true`).
This title works even when normal queue titles are disabled. Existing configuration
files use built-in defaults for these new settings; add the settings to customize
them and run `/lvq reload`.

---

## 🤝 Contributions

Pull requests are welcome!  
Feel free to fork the project and submit improvements or fixes.

---

## 📜 License

MIT License — feel free to use, modify, and share.
