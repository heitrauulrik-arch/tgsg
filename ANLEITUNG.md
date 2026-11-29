# Obsidian Client – Version 0.11.0

Fabric-Mod für Minecraft **1.21.11** (Mojang-Mappings).
Module: Activity Inspector, ESP, Chunk Finder, Freecam, Block ESP, Nametags.
GUI öffnen mit **Rechte Shift**, Freecam mit **F6**. Jedes Modul hat zusätzlich eine eigene
Umschalt-Taste (Optionen → Steuerung → Sonstiges, standardmäßig frei).

## Am einfachsten: GitHub baut die .jar für dich

1. Auf github.com einloggen → oben rechts **+** → **New repository** → Name z. B. `obsidian-client`,
   **Private** auswählen → **Create repository**.
2. Auf der leeren Repo-Seite **„uploading an existing file“** anklicken.
3. Den **Inhalt** des Ordners `obsidian-client` (nicht den Ordner selbst) ins Fenster ziehen –
   also `src`, `.github`, `build.gradle`, `settings.gradle`, `gradle.properties`, `ANLEITUNG.md`.
   Wichtig: Der versteckte Ordner `.github` muss mit. Unter Windows im Explorer
   „Ansicht → Ausgeblendete Elemente“ anhaken, falls du ihn nicht siehst.
4. **Commit changes** klicken.
5. Oben auf den Reiter **Actions** → der Build läuft automatisch (ca. 3–5 Minuten).
6. Grüner Haken → den Lauf anklicken → unten bei **Artifacts** auf **obsidian-client** klicken.
   Du bekommst eine ZIP mit der fertigen `.jar`.
7. Roter Haken → den Lauf öffnen, den Schritt **„Mod bauen“** aufklappen und mir die
   Fehlermeldung schicken (Screenshot reicht).

## Alternativ: selbst bauen (einmalig ca. 10 Minuten)

Du brauchst **Java 21** (z. B. Temurin 21 von adoptium.net).

**Weg A – am einfachsten (empfohlen):**
1. Geh auf https://fabricmc.net/develop/template
2. Mod Name: `Obsidian Client`, Mod ID: `obsidianclient`, Package: `dev.obsidian.client`,
   Minecraft-Version **1.21.11**, Mappings **Mojang**. Keine Split-Sources, kein Kotlin, kein Data-Generation.
3. ZIP herunterladen und entpacken.
4. Im entpackten Projekt den Ordner `src` **löschen** und den `src`-Ordner aus diesem Paket hineinkopieren.
5. In dem Ordner ein Terminal öffnen und `gradlew build` ausführen (Windows: `.\gradlew.bat build`).
6. Die fertige Datei liegt in `build/libs/obsidian-client-0.9.0.jar`
   (nimm die ohne `-sources`).

**Weg B – direkt dieses Paket:** Öffne den Ordner in IntelliJ IDEA (kostenlose Community-Version)
als Gradle-Projekt und starte den Gradle-Task `build`. Falls die Versionen in
`gradle.properties` nicht mehr passen, trag die von https://fabricmc.net/develop ein.

## Installieren

1. Fabric Loader für 1.21.11 installieren (https://fabricmc.net/use/installer).
2. In den `mods`-Ordner: **Fabric API** für 1.21.11 + `obsidian-client-0.9.0.jar`.
3. Starten, auf den Server, **Rechte Shift** drücken.

## Update auf GitHub einspielen

Im Repo auf **Add file → Upload files**, den Ordner `src` und die Datei `gradle.properties`
hineinziehen und **Commit changes** klicken. Gleichnamige Dateien werden überschrieben,
der Build startet automatisch.

## Neu in 0.11.0 – genauer finden, Freecam sieht alles, eigener Name versteckt

**Activity Inspector – Genauigkeit** (neuer Abschnitt, die Erkennung selbst bleibt wie bei maxaddon):
- **Fundhöhe zeigen:** Chat und Meldung nennen jetzt die Höhe, z. B. „Base erkannt: 4328, -1992 · Y -16 bis -1“.
  In der Welt erscheint ein roter Rahmen um genau diese 16 Blöcke Höhe, dazu ein Schild „Base · Y … bis …“.
- **Lichtquellen suchen:** In den auffälligen Sections (und je einer darüber/darunter) wird das Blocklicht
  nach Fackeln, Laternen usw. abgesucht und gelb markiert – auch wenn der Server die Blöcke versteckt.
  Lava-Seen und natürliche Leuchtblöcke zählen nicht. Im Chat steht die hellste Quelle mit X Y Z.
- „Lichtquellen ab“ (Standard 10) legt fest, ab welcher Lichtstärke gesucht wird.

**Freecam – Sicht:**
- **Alles sehen:** Minecraft hat bisher alles ausgeblendet, was vom Spieler aus verdeckt wirkt – in Stein
  oder Höhlen sah man fast nichts. Jetzt rendert die Kamera wie im Zuschauermodus (wie bei Meteor).
- **Nachtsicht:** Höhlen sind hell, solange die Freecam an ist. Der Effekt existiert nur bei dir und
  verschwindet beim Ausschalten wieder (echte Nachtsicht vom Server wird nicht angefasst).

**Nametags:** neue Einstellung **„Eigenen Namen ausblenden“** (Standard an) – kein Namensschild über
dir in F5 oder Freecam. Gilt auch, wenn das Nametags-Modul aus ist.

## Neu in 0.10.0 – Activity Inspector erkennt jetzt wie maxaddon

**Neue Erkennung (das Wichtigste):** Der Inspector sucht nicht mehr nach Fackeln/Blocklicht,
sondern prüft – genau wie maxaddon – die **Himmelslicht-Daten, die der Server mit jedem Chunk
schickt**, und zwar direkt aus dem Paket, bevor der Client sie verarbeitet.
Gemeldet wird ein Chunk, sobald eine Section komplett unter Y 62 (also bis Y 47) ein
Himmelslicht-Feld mitschickt, das **zwar vorhanden, aber überall 0** ist. Unberührte Höhlen
schicken dort normalerweise gar keine Daten – ein solches Nullen-Feld entsteht, wenn dort
jemand gebaut oder gegraben hat.

- Geprüft werden Chunks bis 32 Chunks um dich herum, bis zu 4096 Pakete pro Tick.
- Unter Y 0 pausiert die Erkennung (wie bei maxaddon).
- Funde werden **pro Server und Dimension gemerkt** (auch nach Reconnect) – derselbe Chunk meldet
  nicht zweimal. „Markierungen → Vergessen“ setzt das zurück.
- Markierung: **rote Platte auf Y 64–65 über dem ganzen Chunk**, sichtbar bis 16 Chunks.
  „Abgerundet“ fasst benachbarte Chunks zu einer Platte mit runden Ecken zusammen.
- Standardwerte wie bei maxaddon: Deckkraft 140, RTP-Verzögerung 40 Ticks, tpahere-Timeout 20 s,
  alle RTP-Regionen aus (einmal deine Region einschalten!).
- RTP-Takt, Crown-Ablauf und Reconnect (70 Ticks Wartezeit) laufen exakt wie bei maxaddon.
- Die alten Einstellungen „Mindest-Lichtstärke“, „Nur unter Y“ usw. sind weg – maxaddon hat sie nicht.

## Neu in 0.9.0 – Activity Inspector komplett neu (Base-Finder wie bei maxaddon)

Der alte Activity Inspector (Spielerliste, Schacht- und Item-Alarm) ist raus. Der neue funktioniert wie
der Activity Inspector aus maxaddon – komplett neu geschrieben, ohne fremden Code und ohne Lizenzprüfung.

- **RTP-Schleife:** schickt `/rtp eu west`, `/rtp eu central`, `/rtp east`, `/rtp west`, `/rtp asia`,
  `/rtp oceania` (auswählbar) der Reihe nach, mit einstellbarer **Verzögerung** (Ticks).
  Start/Stopp per Knopf im GUI oder per Befehl **`/artp start`**, **`/artp stop`**, **`/artp status`**.
- **Base-Erkennung über Lichtdaten:** sucht künstliche Lichtquellen unter der Erde (Fackeln, Laternen,
  Glowstone …) – auch wenn der Server die Blöcke versteckt, verrät sich das Licht. Natürliches Licht
  (Lava-Seen, Glühflechten, Leuchtbeeren, Amethyst, Magma, Sculk, Trial-Kammern, Antike Städte) wird
  ignoriert. Einstellbar: Mindest-Lichtstärke, nur unter Y, nur ohne Himmelslicht, Quellen pro Chunk.
- **Markierung:** Slab über dem erkannten Chunk in der Höhe der Base, Box-Stil **Standard** oder
  **Abgerundet**, Linien-Deckkraft 0–255. Meldung oben rechts und Chat-Zeile (mit Koordinaten) beim ersten Fund.
- **Bei einem Fund während RTP:** Verbindung trennen und RTP pausieren – oder mit **Crown-Account**:
  RTP sofort stoppen, 1 s warten, `/tpahere <Name>` senden, nach dem **Timeout** weiter-RTPen
  (Timeout 0 = an der Base bleiben). Crown-Name direkt im GUI eintippen.
- **Auto-Reconnect:** nach einem unerwarteten Verbindungsabbruch automatisch neu verbinden und weiter-RTPen.
  Selbst trennen oder ein Base-Fund stoppen das RTP.
- Optional: RTP-Status oben in der Bildschirmmitte (nächste Region, Countdown).

Außerdem: Beim Welt- bzw. Serverwechsel (z. B. nach RTP in eine andere Welt oder Reconnect) gingen bisher
manchmal die ersten Chunks für Chunk Finder und Block ESP verloren – behoben.

## Neu in 0.8.0 – große Überarbeitung

**Überall**
- **Markierungen sitzen jetzt exakt:** ESP, Block ESP, Chunk Finder und Nametags benutzen dieselbe
  Kamera-Matrix wie Minecraft. Sprint-FOV, Tränke, Kamerawackeln und Schaden-Neigung verschieben
  nichts mehr (vorher „Bekannte Grenze“). Anzeige im ESP unter Extras → „Kamera-Abgleich: Exakt“.
- **GUI:** Zahlen-Einstellungen sind jetzt **Schieberegler** (klicken oder ziehen), jede Kachel zeigt
  einen **Live-Status** („2 Spieler in Sicht“, „3 verdächtige Chunks“ …) und ihre Taste,
  **Rechtsklick auf eine Kachel** schaltet das Modul direkt an/aus, Seiten gleiten weich herein,
  Scrollen ist geglättet, neuer Knopf **„Zurücksetzen“** (zweimal klicken) pro Modul.
- **Eigene Taste je Modul** (Optionen → Steuerung), beim Umschalten kommt eine kurze Meldung.
- **Meldungen** rücken weich nach, gleiche Meldungen werden zusammengefasst („×3“).
- Ein Fehler in einem Modul bringt nie mehr das Spiel zum Absturz – es gibt eine Meldung.
- Einstellungen werden absturzsicher gespeichert.

**Activity Inspector** (in 0.9.0 ersetzt)
- Neues HUD: eine Karte pro Spieler mit Lebensbalken, **„Was er gerade macht“** (baut *Stein* ab,
  Elytra, schwimmt, schleicht, sprintet, isst/benutzt, reitet, schläft, AFK), **Richtungspfeil**
  zu ihm, gehaltenes Item und Rüstung als **Icons**.
- Größe, max. Anzahl Spieler und neue Position „Links Mitte“ einstellbar.
- Schacht- und Item-Meldungen enthalten die Himmelsrichtung (z. B. „NO“). Zerfallendes Laub und
  Pflanzen lösen keinen Schacht-Alarm mehr aus.

**ESP**
- Spieler-Farbe nach Abstand (optional), Lebensbalken im 2D-Modus, Geräusch-Orte pulsieren kurz.
- Item-Namen: höchstens die 40 nächsten, damit große Haufen nicht alles zukleistern.

**Chunk Finder**
- Neue Verdachtsfälle: **Live-Abbau** (Blöcke, die andere gerade abgebaut haben), **Baublöcke**
  (Beton, Glas, Wolle, Teppich …) und **Felder & Pfade**.
- **Mini-Radar** (optional): Karte der Chunks um dich, verdächtige leuchten türkis.
- Meldung mit Himmelsrichtung; jeder Chunk wird **nur einmal** gemeldet, auch wenn du weggehst und
  wiederkommst (optional erneut, wenn die Punkte stark steigen).
- Schneller: Scans laufen mit Zeitbudget, Block-Kategorien werden zwischengespeichert.

**Freecam**
- Klicks, Abbauen und Benutzen werden blockiert, die eigene Hand ausgeblendet (wie bei Meteor).
- Weiches Anfahren/Bremsen, Anzeige oben (Position, Abstand, Tempo), Knopf „Kamera zurück zu dir“.

**Block ESP**
- Zusammenhängende Blöcke (Erzadern, Doppelkisten, Betten) bekommen **einen gemeinsamen Umriss**
  ohne innere Kanten – wie bei Meteor. Tracer nur einer pro Gruppe.
- Abgebaute/neu gesetzte Blöcke werden **sofort** übernommen statt erst beim Neu-Scan.
- Neu: Lapis, Redstone-Erz, Öfen & Werkbänke, Endportal-Rahmen. In der Ferne leicht ausgeblendet.

**Nametags**
- Rüstung und Items als **Icons mit Haltbarkeit** über dem Namen (wie bei Meteor),
  Leben als Zahl/Balken/beides, optional Ping.

## Neu in 0.3.0

- **ESP wie bei Meteor:** Modus Box (3D), 2D oder Leuchten (Umriss), Form Linien/Flächen/beides,
  Füllung in %, Linienstärke, Farben je Entity-Art (Spieler orange, Monster, Tiere, Wassertiere,
  Fledermäuse, Items, Sonstiges), Verblassen in der Nähe, anvisiertes Ziel hervorheben,
  Tracers zu Körper/Kopf/Füßen.
- **Freecam (F6):** Kamera fliegt frei, dein Spieler bleibt stehen und ist sichtbar.
  WASD, Springen = hoch, Schleichen = runter, Sprinten = 3× schneller.
  Geht automatisch aus bei Schaden, Tod oder Weltwechsel (einstellbar).
- **Block ESP:** Diamanten, Antiker Schutt, Smaragd, Gold, Eisen, Spawner, Kisten & Fässer,
  Shulker, Ender-Kiste, Betten, Nether-Portal – jeweils eigene Farbe, Linien/Flächen,
  Tracers, Reichweite, Maximalanzahl. Nahe Chunks werden alle 2 s aktualisiert.
- **Chunk Finder:** zeigt die genauen Fundstellen (kleine türkise Boxen), erkannte Gänge
  (wie TunnelESP), Tracer zu Funden, Flächen-Markierung, Aufschlüsselung je Chunk
  („Deepslate, Redstone“) in Label, Meldung und Fundliste, einstellbare Tiefe für die Gang-Suche.
- **Einstellungen werden gespeichert** (config/obsidianclient.properties).
- Alles ist jetzt in echten Bildschirm-Pixeln gezeichnet → dünnere, saubere Linien.

## Bekannte Grenzen

- Falls ein anderes Mod (z. B. Shader) die Kamera-Matrix ersetzt, rechnet der Client automatisch
  wie früher aus dem FOV („Kamera-Abgleich: Näherung“ im ESP).
- Falls der Build einen Fehler zeigt: Screenshot vom roten Schritt schicken.
