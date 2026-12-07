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
- ⏸️ Holds the queue while the main server is down and resumes automatically when it is back
- 🌍 Messages and tab list in 13 languages, picked from each player's Minecraft language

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
`config.yml` holds the queue settings and turns each message display on or off.

### Languages

All player-facing text (queue position, "8b8t is full", the server-down notice, "Connecting to 8b8t..."
and the queue tab list) is in `Localization/<language>.yml` in the plugin folder, in the same 13 languages
as 8b8tCore: `ar`, `en`, `es`, `fr`, `he`, `hi`, `it`, `ja`, `nl`, `pt`, `ru`, `tr` and `zh`.
Each player sees the file for their Minecraft client language, and any other language falls back to `en.yml`.
Missing files are created on start-up; edits are picked up by `/lvq reload`. A message left out of an edited
file falls back to the built-in text, and setting a message to `""` hides it.

The main server is checked every second (with a three-second ping timeout). While it is
unreachable, players keep their normal or priority queue positions and nobody is sent over
until it responds again. The tab list, title and hotbar keep showing the normal queue
information, and each periodic chat position message is followed by
`server-down` from the language files ("8b8t is down. The queue is temporarily paused").
Set it to `""` to turn it off.

---

## 🤝 Contributions

Pull requests are welcome!  
Feel free to fork the project and submit improvements or fixes.

---

## 📜 License

MIT License — feel free to use, modify, and share.
