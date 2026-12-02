<p align="center"><img src="docs/logo.png" width="160" alt="AX-HUD-Logo"></p>

<p align="center"><a href="README.md">English</a> · <a href="README.tr.md">Türkçe</a> · <b>Deutsch</b> · <a href="README.zh.md">中文</a></p>

# AX-HUD: Videomonitor, HUD und Ansager für die AX12

> **Haftungsausschluss:** AX-HUD ist ein unabhängiges Open-Source-Projekt und steht in keiner offiziellen Verbindung zu RadioMaster; es wird von RadioMaster weder unterstützt noch empfohlen. Die Nutzung erfolgt auf eigenes Risiko. Die App liest Telemetriedaten nur aus und schreibt keine Einstellungen auf die Fernsteuerung. Für deine Ausrüstung, Konfiguration und Flugsicherheit bist allein du verantwortlich.

> **Zum RadioMaster SDK:** Die Release-APK enthält die Bibliotheken des AX SDK von RadioMaster. Das SDK-Repository hat inzwischen eine Lizenzdatei (RadioMaster, Nov. 2026), die Nutzung, Kopie und Weitergabe der SDK-Binärdateien und -Header erlaubt, auch kommerziell; zuvor habe ich RadioMaster im November 2026 zuerst über den Support und dann mit einem Issue im SDK-Repository gefragt. Der SDK-Entwickler antwortete dort: „we do not impose any restrictions on the use or redistribution of the sdk“ (RadioMaster schränkt die Nutzung und Weitergabe des SDK nicht ein). Das war eine Aussage in einem öffentlichen Issue, bevor die Lizenzdatei hinzukam. Nennen RadioMaster oder die Autoren des SDK andere Bedingungen oder bitten sie mich aufzuhören, nehme ich die Bibliotheken umgehend aus den Releases. Einzelheiten (Englisch): [README.md](README.md#the-radiomaster-sdk-what-is-settled-and-what-is-not). Das ist keine Rechtsberatung.

**AX-HUD** ist eine Android-App für die RadioMaster AX12. Sie **liest** nur von der Fernsteuerung und schreibt nie eine Einstellung.

## Was sie kann

* Zeigt das Video vom HDMI-Eingang im **Vollbild**; ohne Bild erscheint unten eine schmale Statusleiste, und sie verbindet sich von selbst neu.
* **Spricht Ansagen** nach Regeln, die du selbst schreibst, z. B. `ch5 >= 1500 -> Motoren scharf`. Die Regeln bearbeitest du in der App: Schwellen, `and`/`or`-Logik, Schaltererkennung, Live-Werte wie `{vbat/6:2}`.
* Eine **Warn-Statusleiste** mit derselben Logik (kritisch = rot und blinkend, Warnung = gelb, Info = blau; auf Wunsch nach N Sekunden ausgeblendet).
* **Einblendungen:** Stick-Ansicht und Aux-Schalterbalken (Namen änderbar, umkehrbar), Flugstatistik (Höchstgeschwindigkeit, Maximalhöhe, Spitzenstrom), Radar und Checkliste vor dem Flug.
* **Menü:** zehn Kacheln: Soundregeln, Sprache, Akku, Fluggerät und Sonnenlicht in der ersten Reihe; Dashboard/Video, Karte + Video, Flugprotokolle, Einstellungen und Beenden in der zweiten.
* **Flug-Logs und Replay:** jeder Flug wird in eine CSV-Datei geschrieben (standardmäßig aus) und auf der Fernsteuerung wiedergegeben: Radar, Sticks, Kanalbalken, Diagramme und eine flüssige **3D-Ansicht** des Flugs (neu in 1.13).
* **Einrichtungsassistent:** führt neue Nutzer durch Sprache, Bild, Funkverbindung, Fluggerät und Akku, Arm-Schalter (wird durch Umlegen gefunden) und Stimme; jeder Schritt ist überspringbar.
* **Dritte Seite, Karte + Video:** Live-Karte (mit Spur, Fluggerät, Home und Entfernungsringen) und Video zusammen; eines groß, eines klein, ein Tipp tauscht sie. Das kleine Fenster lässt sich verschieben und in der Größe ändern. Die Karte läuft, sobald ein GPS-Fix da ist, auch vor dem Scharfschalten.
* **Videoaufnahme (Testoption, standardmäßig aus):** bei scharf oder mit der Aufnahmetaste; die Aufnahme läuft im 3D-Replay in einem kleinen Fenster im Takt des Flugs. Die Kamera wird dabei nicht neu gestartet.
* **Updates von GitHub:** Einstellungen > Updates. Zwei Kanäle: Nightly (jeder Push) und Stable (Releases). Details: [UPDATES.md](UPDATES.md).
* **Sprache:** Englisch, Türkisch, Deutsch, Chinesisch. Einstellungen > Sprache. Die Stimme kann eine andere Sprache sprechen als die Anzeige.

## Neu

**1.17.6: Videoaufnahme und die Seite Karte + Video**

* **Einrichtungsassistent.** Der erste Start öffnet statt Text acht kurze, überspringbare Seiten: Sprache, Bild (drehen und anpassen, während man es sieht), Funkverbindung, Fluggerät und Akku (die Zellenzahl lässt sich vom Akku ablesen), Arm-Schalter (umlegen, und die App findet Kanal und Schwellen) und Stimme. Erneut starten unter Einstellungen > Info.
* **Kartenbereich vor dem Flug laden.** *Bereich laden...* auf der Kartenseite (und Einstellungen > Anzeige) nimmt einen getippten oder eingefügten Mittelpunkt (`36.8121, 34.6415`), einen Radius von 0,2 bis 10 km und die größte Detailstufe; vor dem Laden zeigt es Kachelzahl und ungefähre MB, lädt dann Kachel für Kachel vom weitesten Zoom an, mit Abbrechen. Höchstens 3000 Kacheln: die öffentlichen Kartenserver wünschen kein Massenladen.
* **Karte + Video, eine dritte Seite.** Die MENÜ-Kachel *Karte + Video* zeigt eine Live-Karte und das Video zusammen: eines füllt den Bildschirm, das andere ist ein kleines Fenster; ein Tipp auf das kleine Fenster tauscht beide (die Wahl wird gemerkt). Auf dieser Seite liegen keine Karten, Sticks, Warnleiste oder Freigabe-Chip über dem Bild.
* **Videoaufnahme (Test).** Einstellungen > Experte > Videoaufnahme: Aus, Bei scharf oder eine Aufnahmetaste auf dem Videobildschirm. Die Datei ist das saubere Kamerabild (MP4) und läuft im 3D-Replay in einem kleinen Fenster im Takt des Flugs.

**1.17: Hügel unter dem 3D-Replay (1.17.0)**

* **Der Boden steigt und fällt.** Die Karte im 3D-Replay liegt jetzt auf Hügeln: eine grobe Form des echten Geländes, nur zum Ansehen, ohne Höhenlinien und ohne Beschriftung. Die Höhen sind nicht exakt, und die Flugspur behält die aufgezeichneten Höhen, das Band kann also durch einen Hügel scheinen. Einstellungen > Display > Hügel in 3D: Aus, Echte Größe, Doppelt so hoch, Dreimal so hoch. Die Höhen kommen von den öffentlichen AWS Terrain Tiles (pro Flug wenige kleine Dateien, auf dem Funkgerät gespeichert); ohne sie bleibt der Boden flach.

**1.16: eine Karte unter dem 3D-Replay (1.16.0 und 1.16.1)**

* **Eine echte Karte auf dem Boden des 3D-Replays.** Kartenkacheln liegen in Perspektive unter dem Band, als **Straßenkarte** (OpenStreetMap), **Geländekarte** (OpenTopoMap), **Satellitenbilder** (Esri) oder von einer eigenen Kachel-Adresse, so siehst du, wo der Flug entlangging. Die Kacheln eines Fluges werden einmal geladen, wenn du sein Replay öffnest, und auf dem Sender gespeichert; die Karte erscheint also auch auf dem Flugplatz ohne Netz. Die Karten-Taste im Replay öffnet ein Menü (Aus, Straßenkarte, Satellit, Gelände); Einstellungen > Anzeige hat den Schalter, den Kartentyp und die eigene Adresse.

**1.15: Flugwerkzeuge (1.15.0)**

* **Rückflugreserve.** Eine Karte im HUD vergleicht, was im Akku übrig ist, mit dem, was der Heimflug braucht, mit Sprachansage, bevor der Spielraum aufgebraucht ist. Die Werte gehören zu jedem Akku (Einstellungen > Akkus).
* **Manöver und Sturzflug-Bericht** in der Wiedergabe (Sturzflüge, Rollen, Flips, mit Marken auf der Leiste), eine **Flugzusammenfassung** und **Export** als GPX, KML, CSV oder Berichtstext, auf Wunsch ohne GPS-Positionen.
* **Sichern und Wiederherstellen** mit Auswahl des Inhalts, Datum der letzten Sicherung und Erinnerung nach 30 Tagen.
* **Ein Layout je Flugzeug**, abschaltbar.

**1.14: der Replay-Player (1.14.0)**

* **Eine Videoplayer-Leiste.** Eine Suchleiste über die ganze Breite mit einer Marke für jedes Ereignis, Stopp, voriges und nächstes Ereignis, 10 Sekunden zurück und vor, Wiedergabe oder Pause, Tempo (0,5x bis 8x) und Schleife.
* **Eine Leiste rechts** mit Schließen, Kamera (Verfolger, Orbit, Pilot, Oben), Fluggerät, Spurfarbe (Tempo oder Höhe), Karten ein oder aus und Schnappschuss.

**1.13: der 3D-Flugreplay (1.13.0 bis 1.13.4)**

* **3D-Replay.** Ein aufgezeichneter Flug wird hinter den Karten in 3D gezeichnet: ein nach Geschwindigkeit eingefärbtes Band über einem flachen Boden mit Horizont
  und Raster, das Fluggerät, ein grüner HOME-Ring und Flaggen für Start, jeden Flugmodus-Wechsel, das Ende des Genehmigungsfensters, den weitesten Punkt, den
  höchsten Punkt, die Höchstgeschwindigkeit und die Landung.
* **Flüssige Bewegung.** Das Log enthält Position und Lage etwa einmal pro Sekunde; das Fluggerät bewegt sich auf einer glatten Kurve durch diese Punkte
  (unabhängig von der Bildrate), ohne Stufen und Ecken.
* **Drei Kameras, zwei Modelle.** Verfolger, Orbit (ziehen zum Drehen, mit zwei Fingern zoomen) und Pilot; das Fluggerät kann als Quad oder als Flugzeug gezeichnet werden.
* **Die Replay-Leiste blendet sich selbst aus:** nach vier Sekunden ohne Berührung, bei jeder Berührung kommt sie zurück; sie verdeckt so die Sticks und die unteren Karten nicht mehr.
* **Behoben (1.13.2):** Das 3D-Modell zeigte den Nickwinkel (Pitch) falsch herum; im Log ist Pitch bei Nase unten positiv.
* **Besser lesbar (1.13.3, 1.13.4):** ein Pfeil entlang der Flugrichtung und ein Dreieck am Boden, Flugzeug und Quad aus gefüllten Formen, etwas größere Modelle, höhere Verfolgerkamera.

**1.12: Einstellungen in Tabs und ehrliche Logs (1.12.0 und 1.12.1)**

* **Einstellungen in Tabs mit Suchfeld** (1.12.0); die beiden Diagnose-Gruppen wurden zusammengelegt.
* **Behoben (1.12.1):** Die drei RSSI-Spalten eines Flug-Logs wurden als vorzeichenlose Bytes geschrieben (-201 statt -55 dBm); die echte Log-Rate wird angegeben;
  `win_left` ist in Minuten und nach Ende des Fensters negativ; die Spaltenbeschreibungen wurden korrigiert.
* Community-Dateien: Issue-Vorlagen und `SECURITY.md`.

Die vollständige Liste: [CHANGELOG.md](CHANGELOG.md). Details zum 3D-Replay stehen im [englischen README](README.md#3d-replay).

## Voraussetzungen und Installation

* RadioMaster **AX12** (Android 9). Getestet vom Autor: Systemupdate Oktober 2026, INAV 9.1, ExpressLRS. Andere Aufbauten sind **ungetestet**.
* Lade `ax-hud.apk` von der Seite **Releases** herunter (die Version mit dem Patch für die serielle Sperre; sie läuft auf der AX12) und installiere sie.
* **Schließe** die eigene RadioMasterAX-App der AX12: Den seriellen Port kann immer nur eine App nutzen. Beim Schließen von AX-HUD wird er zurückgegeben.

## Umgehung der seriellen Sperre

Das SDK greift über Qt's `QSerialPort` auf die serielle Verbindung zu und erstellt dabei eine Sperrdatei. Da eine Android-App kein beschreibbares Sperrverzeichnis hat, kann die Verbindung möglicherweise nicht geöffnet werden. Dann zeigt „Variablen anzeigen“ `radio config: NOT loaded yet` und `mixout msgs` bleibt auf 0.

* Vor dem SDK-Start setzt die App Qt's temporäres Verzeichnis (`TMPDIR`) auf ihren eigenen Datenordner.
* Um die erforderliche `QSerialPort`-Sperrdatei unter Android zu umgehen, verwendet die App einen Speicher-Patch ähnlich dem der offiziellen Demo. Der Patch ist in `ax-hud.apk` enthalten (die CI baut sie mit `-PaxLockPatch=true`); `ax-hud-plain.apk` ist dieselbe App ohne ihn. Der Patch wird nur angewendet, wenn beide Maschinenbefehle exakt den erwarteten Werten entsprechen.
* Schließe zuerst die RadioMasterAX-App der AX12: Zwei Programme dürfen den seriellen Port nicht gleichzeitig verwenden.
* Suche in `adb logcat` nach `qt`, `serial`, `lock` oder `ax12bridge` sowie nach `Failed to create a lock file`.
* Die dauerhafte Lösung wäre eine offizielle Möglichkeit von RadioMaster, die Verbindung zu öffnen. Bitte RadioMaster darum.

## Sicherheit

Die App ist experimentell und nur als **zweite Informationsquelle** gedacht; sie ersetzt nicht das OSD deines Flugcontrollers. Die Nutzung erfolgt auf eigenes Risiko. Fliege im Rahmen der geltenden Vorschriften. Aktualisiere nie während eines Fluges.

## Datenschutz

Die App verbindet sich für Updates mit github.com und sendet keine Daten an andere Stellen. Für die Karte unter dem 3D-Replay und die Seite Karte + Video lädt sie Kartenkacheln vom Kachel-Server des gewählten Kartentyps (OpenStreetMap, OpenTopoMap, Esri oder eigene Adresse); der Server sieht, welches Gebiet angefragt wird, also wo du fliegst (bei geöffneter Seite Karte + Video fragt sie die Umgebung deiner Position an, auch vor dem Scharfschalten). Abschaltbar unter Einstellungen > Anzeige. Eine Videoaufnahme (Testoption, standardmäßig aus) bleibt auf der Fernsteuerung und zeigt, wo du fliegst. Wenn ein GPS-Fix vorliegt, speichert sie die letzte bekannte Position auch während des Fluges und bei einem Verbindungsverlust in `last_position.txt` im App-Ordner auf der Fernsteuerung; das ist unabhängig von den Flugprotokollen. Wenn du Flugprotokolle aktivierst (standardmäßig aus), können auch die CSV-Dateien GPS-Positionen enthalten. Drei schnelle Berührungen oben am Bildschirm, nicht auf MENU, speichern einen PNG-Screenshot des ganzen Bildschirms einschließlich sichtbarer Koordinaten in `Pictures/AX-HUD`. Diese Dateien bleiben auf der Fernsteuerung, sofern du sie nicht kopierst. Veröffentliche keine Protokolle oder Screenshots, die zeigen, wo du fliegst.

## Dank

Danke an **RadioMaster** für die Veröffentlichung des AX SDK, das diese App möglich macht. AX-HUD ist ein unabhängiges Projekt und nicht mit RadioMaster verbunden.

Alle Einzelheiten (Bauen, serielle Sperre, Regeln, Tests) stehen im [englischen README](README.md). Korrekturen an den Übersetzungen: [TRANSLATING.md](TRANSLATING.md).

## Lizenz

AX-HUD ist freie Software unter der **GNU General Public License, Version 3 oder später** (GPL-3.0-or-later) mit einer **zusätzlichen Erlaubnis**, die die Verbindung mit dem AX-SDK von RadioMaster gestattet: [LICENSE](LICENSE). Kurz: Du darfst es benutzen, untersuchen, ändern und weitergeben; gibst du eine geänderte Version oder ein darauf aufbauendes Programm weiter, musst du den Quellcode unter derselben Lizenz weitergeben. Der Rechteinhaber kann einer bestimmten Partei eine gesonderte schriftliche Lizenz zu anderen Bedingungen erteilen; sonst niemand. Das RadioMaster-SDK, die Qt-Bibliotheken und die übrigen Teile im APK behalten ihre eigenen Lizenzen; sie sind mit den vollen Texten in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) und in der App unter *Einstellungen > Über* aufgeführt. Zu Beiträgen siehe [CONTRIBUTING.md](CONTRIBUTING.md).
