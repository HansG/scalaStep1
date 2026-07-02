
### 🔍 Diagnose

__Problem 1 – `.bsp/sbt.json` hat Container-Pfade (nicht WSL-Pfade)__

Die Datei wurde *innerhalb des Dev Containers* generiert und verweist auf:

- `/opt/java/openjdk/bin/java` → existiert __nicht__ in WSL
- `/usr/share/sbt/bin/sbt-launch.jar` → existiert __nicht__ in WSL

Metals kann damit den BSP-Server nicht starten → Extension aktiviert sich nicht → `metals.build-import` ist nicht registriert.

__Problem 2 – `target/`-Verzeichnisse gehören `root`__

```javascript
drwxr-xr-x 3 root root ...  project/project/project/project/target/
```

Diese wurden im Container als root angelegt. sbt bekommt `AccessDeniedException` beim Schreiben → weiterer Blockierer.

---

### ✅ Geplante Fixes

__Fix 1:__ `.bsp/sbt.json` mit korrekten WSL-Pfaden überschreiben:

- Java: `/usr/lib/jvm/java-17-openjdk-amd64/bin/java`
- sbt-launch.jar: `/mnt/c/se/prg/sbt/sbt-1.11.7/bin/sbt-launch.jar`
- sbt-script: `/mnt/c/se/prg/sbt/sbt-1.11.7/bin/sbt`

__Fix 2:__ Besitzer der `project/`-Verzeichnisse auf den aktuellen WSL-User zurücksetzen (per `sudo chown -R`).

Darf ich beide Änderungen durchführen?

Cline has a question:

Soll ich beide Fixes anwenden?

1. `.bsp/sbt.json` mit korrekten WSL-Pfaden überschreiben
2. `sudo chown -R $USER:$U`

---------------

### 🔍 Diagnose: Warum `apt-get update` hängt

__Der `--add-host`-Eintrag gilt nur zur Laufzeit, nicht beim Build.__

Im `devcontainer.json` steht:

```json
"runArgs": ["--add-host=proxy.akdb.net:172.31.150.47"]
```

`runArgs` wird nur an `docker run` übergeben – also wenn der Container __läuft__. Die __Features__ (`git`, `docker-outside-of-docker`) werden aber während `docker build` installiert. Dort ist `--add-host` __nicht aktiv__ → Docker kann `proxy.akdb.net` nicht auflösen → `apt-get update` hängt.

Die Credentials wären über `${localEnv:http_proxy}` korrekt weitergeleitet, aber der Hostname ist nicht erreichbar – daher hängt die Verbindung.

---

### ✅ Einfachste Lösung: Features entfernen

Die beiden Features rufen `apt-get update` auf:

- `docker-outside-of-docker` → __nicht benötigt__ für Metals/Scala-Entwicklung
- `git` → im Basis-Image `sbtscala/scala-sbt` meist nicht enthalten, aber für Metals nicht zwingend nötig (VS Code handelt Git selbst)

Das Image enthält bereits alles: __Java 25, sbt 1.12.11, Scala 3.8.3__ – kein `apt-get` nötig.

__Vorgeschlagene Änderung in `.devcontainer/devcontainer.json`__: Den `"features"`-Block und den `"mounts"`-Block (Docker-Socket, nur für docker-outside-of-docker nötig) entfernen.

Darf ich das anpassen?




-----------------

Sehr gute Frage – hier die genaue Erklärung:

---

## Wann sind `containerEnv`-Variablen sichtbar?

### Kurze Antwort: **Nur zur Laufzeit, NICHT bei `docker build`**

### Detaillierte Erklärung

Der Dev Container Lifecycle hat zwei klar getrennte Phasen:

#### Phase 1: `docker build` (Image-Erstellung)
- Features werden als zusätzliche Schichten gebaut
- `containerEnv` ist **nicht verfügbar** – diese Einstellung wird erst beim `docker run` übergeben
- `runArgs` (inkl. `--add-host`) ist **nicht verfügbar** – gilt nur für `docker run`
- Buildzeit-Variablen wären nur über `"build": { "args": { "HTTP_PROXY": "..." } }` erreichbar, aber das erfordert eine explizite `Dockerfile`-Referenz

#### Phase 2: `docker run` (Container-Start)
- `containerEnv` wird als `-e VAR=wert` an `docker run` übergeben ✅
- `runArgs` (z.B. `--add-host`) wird an `docker run` übergeben ✅
- Ab hier funktioniert der Proxy vollständig

---

## Fazit zu deiner Situation

| Szenario | Proxy verfügbar? |
|---|---|
| Container **läuft** (sbt, Coursier, JVM) | ✅ Ja – via `containerEnv` + `--add-host` |
| VS Code Extensions im Container installieren | ✅ Ja – zur Laufzeit |
| **`docker build` für Features** (apt-get) | ❌ Nein – `containerEnv` greift noch nicht |

### Kann ich auf dem Firmenrechner **gar keine** Dev Container mit Build-Proxy-Bedarf starten?

Nein, es gibt Lösungen – aber sie sind etwas aufwändiger:

**Option A – Build-Args im Dockerfile:**  
Eigenes `Dockerfile.devcontainer` schreiben, das `ARG HTTP_PROXY` deklariert und `apt.conf` für den Proxy konfiguriert. Dann in `devcontainer.json`:
```json
"build": {
  "dockerfile": "Dockerfile.devcontainer",
  "args": {
    "HTTP_PROXY": "${localEnv:http_proxy}",
    "HTTPS_PROXY": "${localEnv:https_proxy}"
  },
  "options": ["--add-host=proxy.akdb.net:172.31.150.47"]
}
```
→ `--add-host` und Proxy-Variablen wären dann auch bei `docker build` aktiv.

**Option B – Features weglassen (dein Fall):**  
Das Image enthält bereits alles (Java, sbt, Scala). Ohne Features kein `apt-get` beim Build → kein Proxy-Problem.

**Option C – Docker BuildKit mit globalem Proxy:**  
In `/etc/docker/daemon.json` (oder `~/.docker/config.json`) den Proxy für alle Docker-Builds global konfigurieren:
```json
{
  "proxies": {
    "default": {
      "httpProxy": "http://GailH:AnidaK+00@proxy.akdb.net:3128",
      "httpsProxy": "http://GailH:AnidaK+00@proxy.akdb.net:3128",
      "noProxy": "localhost,127.0.0.1"
    }
  }
}
```
Das würde jedoch Credentials in einer Datei speichern.

---

**Für dein Projekt** empfiehlt sich **Option B** (Features entfernen) oder **Option A** (wenn du Docker im Container wirklich brauchst). Soll ich einen der Wege umsetzen, wenn du bereit bist?



------------------

Verstanden – hier ist der Plan für Option C.

---

## Plan: Option C – Docker-Client Proxy-Konfiguration

### Wichtige Ergänzung gegenüber meiner früheren Beschreibung

`~/.docker/config.json` mit dem `"proxies"`-Block konfiguriert den **Docker Client**: Er übergibt die Proxy-Einstellungen automatisch als `--build-arg HTTP_PROXY=...` bei jedem `docker build`. Das löst das Credentials-Problem.

Aber es gibt noch das **DNS-Problem**: Während `docker build` kann der Container `proxy.akdb.net` nicht auflösen (kein `--add-host` im Build).

**Lösung**: In der `~/.docker/config.json` statt des Hostnamens direkt die **IP-Adresse** `172.31.150.47` verwenden → kein DNS nötig, kein `--add-host` nötig.

---

### Was wird geändert

**Datei: `~/.docker/config.json`** (in WSL Home-Verzeichnis)

```json
{
  "proxies": {
    "default": {
      "httpProxy":  "http://GailH:AnidaK+00@172.31.150.47:3128",
      "httpsProxy": "http://GailH:AnidaK+00@172.31.150.47:3128",
      "noProxy":    "localhost,127.0.0.1,172.16.0.0/12,::1,.akdb.net"
    }
  }
}
```

Kein Docker-Daemon-Neustart nötig (ist Client-Konfiguration).

---

### Sicherheitshinweis

Die Credentials `GailH:AnidaK+00` stehen im Klartext in der Datei. Die Datei liegt unter `~/.docker/config.json` und ist nur für deinen WSL-User lesbar (`chmod 600` wird gesetzt).

---

### Was danach noch zu tun ist

Nach dieser Änderung sollte der Dev Container beim nächsten **Rebuild** (nicht nur Reopen) `apt-get update` erfolgreich durchführen können – da die Proxy-Einstellungen als Build-Args übergeben werden und der Proxy per IP erreichbar ist.

---

Soll ich das umsetzen? Bitte toggle zu **Act mode**, damit ich die Datei anlegen/anpassen kann.


---------------------

Zwei Dateien wurden angelegt/angepasst:

**Neu: `.devcontainer/Dockerfile.devcontainer`**
Baut auf dem bisherigen Basis-Image auf und nimmt `HTTP_PROXY` / `HTTPS_PROXY` als `ARG` entgegen – `apt-get` nutzt diese automatisch. Es installiert `git` sowie den Docker-CLI-Stack (`docker-ce-cli`, `docker-buildx-plugin`, `docker-compose-plugin`) aus dem offiziellen Docker-Apt-Repository. Das ersetzt die beiden bisherigen devcontainer-Features, die erst nach dem Image-Build und damit ohne Proxy liefen. `--add-host` ist als Build-Option eingetragen, damit der Proxy-Hostname auch während des Builds auflösbar ist.

**Geändert: `.devcontainer/devcontainer.json`**
`"image"` und `"features"` wurden entfernt. Stattdessen gibt es jetzt den `"build"`-Block mit `dockerfile`, `args` (Proxy-Werte aus der Host-Umgebung) und `options` (`--add-host`). Alle Laufzeit-Einstellungen (`runArgs`, `containerEnv`, `mounts`, `customizations`) bleiben unverändert erhalten.

-------------------------

Das Problem ist klar: Der Corporate-Proxy (`proxy.akdb.net`) macht __SSL-Inspection__ — er präsentiert beim HTTPS-Verbindungsaufbau sein eigenes Zertifikat, das im Container-CA-Store nicht enthalten ist. Deshalb schlägt `curl` beim Download des Docker-GPG-Schlüssels fehl.

__Geplante Änderung an `.devcontainer/Dockerfile.devcontainer`:__

1. `curl -k` (kein TLS-Peer-Verify) für den GPG-Key-Download, da der Transport hier nur Hilfsmittel ist — die kryptografische Verifikation übernimmt GPG selbst
2. `Acquire::https::Verify-Peer "false"` als temporäre apt-Konfiguration (nur während des Builds aktiv), damit `apt-get update` mit dem HTTPS-Docker-Repository klappt — wird am Ende des RUN-Blocks wieder gelöscht

Cline has a question:

Soll ich `Dockerfile.devcontainer` mit diesen b

------------------------

Der SSL-Fehler wurde durch korrekte CA-Vertrauenskette behoben — keine unsicheren Workarounds (`-k`, Verify-Peer-Deaktivierung):

**Geänderte Dateien:**

- **`.devcontainer/certs/`** (neu, git-ignoriert): `AKDB-StammCA.crt` und `AKDB-SubCA2.crt` aus `/mnt/c/se/certs/` kopiert — werden nur lokal gebraucht, nicht eingecheckt. Wer den Repo frisch klont, muss sie einmalig selbst kopieren (Anleitung steht im Dockerfile und in `.gitignore`).

- **`.devcontainer/Dockerfile.devcontainer`** (überarbeitet, zwei klar getrennte Schritte):
  1. **Step 1 – CA-Vertrauen**: Zertifikate werden per `COPY` ins Image gebracht, danach `update-ca-certificates` für System-Tools (curl, apt, openssl) und `keytool` für den JVM-eigenen Truststore (sbt, Coursier, Metals). Das geschieht über HTTP-Debian-Repos, die vom Proxy-SSL-Problem nicht betroffen sind.
  2. **Step 2 – Pakete**: Erst jetzt laufen alle HTTPS-Operationen (Docker-GPG-Download per curl, Docker-Apt-Repo) — mit vollem TLS-Verify, weil der Proxy-CA jetzt vertraut wird.

- **`.gitignore`**: Eintrag `.devcontainer/certs/` mit Setup-Anweisung ergänzt.

Nach einem **Rebuild** des Devcontainers sollte der Build ohne SSL-Fehler durchlaufen.

--------------------------

Der SSL-Fehler ist behoben! Neues Problem: Die Basis-Image `sbtscala/scala-sbt:eclipse-temurin-...` basiert auf __Ubuntu Noble__ (erkennbar an `archive.ubuntu.com/ubuntu noble` in der Ausgabe), aber unser Dockerfile trägt das __Debian__-Docker-Repository ein — das gibt es für `noble` nicht, daher der 404.

Fix: `https://download.docker.com/linux/debian` → `https://download.docker.com/linux/ubuntu` (+ GPG-URL entsprechend):

Cline wants to edit this file:

.devcontainer/Dockerfile.devcontainer‎

Ursache des 404-Fehlers: Das Eclipse-Temurin-Basis-Image ist **Ubuntu Noble** (24.04) — nicht Debian. Das Debian-Docker-Repository kennt den Codename `noble` nicht, daher der 404.

**Änderung in `Dockerfile.devcontainer`:**  
Beide Vorkommen von `download.docker.com/linux/debian` → `download.docker.com/linux/ubuntu` (GPG-Key-URL und apt-Source-Zeile). Der Kommentar erklärt den Grund.

Bitte jetzt erneut **Rebuild Container** anstoßen — der SSL-Fehler ist bereits behoben (aus dem letzten Build erkennbar: kein Zertifikatsfehler mehr), und das Ubuntu-Repo kennt `noble`.

