# Figura avatar server

The backend for the ContikRP Figura fork. Players with licensed and pirated Minecraft see each other's
avatars: a player is known by name, and the name belongs to the first client key that logged in with it
(licensed accounts are also confirmed through Mojang and can always reclaim their name).

## Running

Needs Java 17 or newer.

```
java -jar figura-backend-1.1.0.jar
```

The first start writes `figura-backend.properties` next to the jar:

| key | default | |
|---|---|---|
| `port` | `25500` | HTTP and websocket on the same port |
| `data` | `data` | users (`data/users/*.json`) and avatar files (`data/avatars/*.moon`) |
| `motd` | `{"text":"Figura server"}` | shown in the wardrobe, a Minecraft text component |
| `maxAvatarSize` | `524288` | bytes |
| `maxAvatarsPerUser` | `10` | |
| `mojangCheck` | `true` | confirm licensed accounts through Mojang |
| `pingSize`, `pingRate` | `1024`, `32` | bytes per ping, pings per second per player |
| `assetsUpstream` | official Figura server | where the client assets (emoji, translations) are mirrored from |
| `logRequests` | `false` | print every request, not only the failed ones |

Open the port in the firewall. Without a certificate the clients connect with plain http/ws
(the "Secure Connection" setting off); behind nginx or Caddy with a certificate, turn it on.

### systemd

```
[Unit]
Description=Figura avatar server
After=network.target

[Service]
WorkingDirectory=/opt/figura-backend
ExecStart=/usr/bin/java -Xmx256m -jar figura-backend-1.1.0.jar
Restart=always

[Install]
WantedBy=multi-user.target
```

## Console

Commands typed into the server window: `users` (everybody, the last seen first), `user <name>`,
`online`, `free <name>` (forget a user and log them out; the name goes to the next one to log in), `stop`.

## Moving a name to another computer

The client keeps its key in `figura/identity.key`. Copy that file to the other computer, or type
`free <name>` in the server console to free the name.
