# Resumo

Schnell zwischen Musik und Hörspielen auf Spotify wechseln, ohne die Stelle zu verlieren.

Hörspiele sind bei Spotify meistens ganz normale Alben. Macht man zwischendurch Musik an, muss man hinterher suchen, bei welcher Folge und welchem Kapitel man war. Das hat mich genervt, deshalb gibt es diese App. Sie merkt sich die Stelle, und bei der Musik auch gleich die Playlist und das Lied.

Ich höre damit Die drei ???, John Sinclair, Sherlock Holmes und van Dusen. Andere Serien kann man selbst hinzufügen. Abgespielt wird alles in der Spotify-App, Resumo steuert sie nur. Man braucht Spotify Premium.

<p>
<img src="bilder/start.png" width="24%" alt="Startseite mit der laufenden Folge">
<img src="bilder/serien.png" width="24%" alt="Übersicht der Serien">
<img src="bilder/folgen.png" width="24%" alt="Neue Folgen einer Serie">
<img src="bilder/musik.png" width="24%" alt="Reiter Musik">
</p>

Die Serien und Cover auf den Bildern sind ausgedacht.

*Android app that remembers where you stopped in audio dramas on Spotify, so you can play music in between. German only.*

## Was sonst noch drin ist

- Alle Folgen einer Serie als Liste, gehörte kann man abhaken
- Wenn eine Folge zu Ende ist, kommt die nächste (abschaltbar)
- Sleeptimer. Kurz vor Schluss wird es leiser, dann reicht Pause am Kopfhörer oder Schütteln für 10 Minuten mehr
- Wer eingeschlafen ist, bekommt morgens die Stelle vorgeschlagen, an der er zuletzt noch wach war
- Android Auto, mit einem Knopf zum Wechseln zwischen Hörspiel und Musik
- Anzeige auf dem Sperrbildschirm
- Bescheid bei neuen Folgen
- Shuffle geht bei Hörspielen aus und bei Musik wieder an
- Hörstände als Datei sichern, zum Beispiel fürs nächste Handy

## Installieren

Läuft ab Android 8. Nach dem Installieren zeigt die App auf der Startseite immer den nächsten Schritt, hier steht alles noch mal ausführlich.

1. APK unter „Releases“ herunterladen und öffnen. Android fragt, ob das erlaubt ist, und Play Protect meckert eventuell, weil die App nicht aus dem Play Store kommt.
2. In den Einstellungen der App den Benachrichtigungszugriff erlauben. Darüber sieht sie, was in Spotify läuft. Ist der Schalter grau: App-Info öffnen, oben rechts ⋮, „Eingeschränkte Einstellungen zulassen“.
3. In der App-Info den Akku auf „Nicht eingeschränkt“ stellen, sonst beendet Android die App irgendwann.
4. Mit Spotify verbinden. Dafür braucht jeder eine eigene Client-ID, die kostet nichts:
   - Im [Spotify-Dashboard](https://developer.spotify.com/dashboard) anmelden und auf „Create app“ tippen
   - Als Redirect URI `http://127.0.0.1:8898/callback` eintragen und „Web API“ ankreuzen
   - Die Client ID in Resumo einfügen und auf „Verbinden“ tippen

### Updates

Am einfachsten mit Obtainium. Das gibt es nicht im Play Store, aber bei [F-Droid](https://f-droid.org/packages/dev.imranr.obtainium.fdroid/) oder direkt auf [GitHub](https://github.com/ImranR98/Obtainium/releases). In Obtainium dann `https://github.com/IceValrock/resumo` hinzufügen, und es meldet neue Versionen. Sonst einfach die neue APK über die alte installieren, die Hörstände bleiben.

### Android Auto

Einmal freischalten, weil die App nicht aus dem Play Store kommt:

1. In den Handy-Einstellungen nach „Android Auto“ suchen.
2. Ganz unten zehnmal auf die Version tippen.
3. Oben rechts auf ⋮, dann Entwicklereinstellungen, dort „Unbekannte Quellen“ einschalten.
4. Handy neu mit dem Auto verbinden.

Nach einem Update war Resumo bei mir einmal aus dem Auto verschwunden. Handy neu starten hat geholfen. Sonst unter „Launcher anpassen“ nachsehen, ob der Haken gesetzt ist.

## Fehler und Ideen

Gerne [hier melden](https://github.com/IceValrock/resumo/issues/new/choose). Ist ein Hobbyprojekt, kann also etwas dauern.

## Mit KI gebaut

Den Code hat eine KI geschrieben. Die Ideen sind von mir, und ich benutze die App selbst.

## Datenschutz

Keine Werbung, keine Statistik, kein eigener Server. Die App redet nur mit Spotify. Deine Hörstände liegen auf dem Handy und, falls eingeschaltet, in der Google-Sicherung. Die Spotify-Anmeldung wird nicht mitgesichert.

## Selbst bauen

Du brauchst JDK 17 oder neuer und das Android SDK (Plattform 36).

```
./gradlew testDebugUnitTest assembleDebug
```

Die APK liegt danach in `app/build/outputs/apk/debug/`. Sie ist anders signiert als die veröffentlichte und lässt sich nicht darüber installieren.

Für eine signierte Version lege `signing/release.p12` (Alias `merker`) und `signing/signing.properties` mit `password=…` an. Der Ordner wird von Git ignoriert und darf nie hochgeladen werden.

## Lizenz

Copyright (C) 2026 die Mitwirkenden von Resumo. Lizenz: [GNU GPL Version 3](LICENSE), ohne jede Gewährleistung.

Dies ist ein unabhängiges, privates Projekt. Es stammt nicht von Spotify oder den Verlagen und wird von ihnen nicht unterstützt. Spotify und die Namen der Hörspielserien gehören ihren jeweiligen Inhabern.
