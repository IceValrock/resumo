# Resumo – Hörspiele weiterhören

**Schnell zwischen Musik und Hörspielen auf Spotify wechseln, ohne deine Stelle zu verlieren.**

Viele Hörspiele liegen bei Spotify als normale Musikalben. Hörst du zwischendurch Musik, ist deine Stelle weg. Resumo merkt sie sich:

1. Du hörst ein Hörspiel.
2. Du wechselst zur Musik.
3. Ein Tipp, und das Hörspiel läuft genau dort weiter. Zurück zur Musik geht es genauso.

Funktioniert am Handy und in Android Auto, zum Beispiel mit Die drei ???, John Sinclair, Sherlock Holmes und Professor van Dusen, sofern die Folgen bei Spotify als Album liegen.

**Gut zu wissen:** Du brauchst Spotify Premium. Außerdem verbindest du die App einmal mit Spotify, dafür legst du dort eine eigene Kennung (Client-ID) an. Das kostet nichts extra, [die Anleitung steht unten](#installieren). Resumo spielt nichts selbst ab und lädt nichts herunter, der Ton kommt immer aus der Spotify-App.

*English: Android app that remembers your position in audio dramas on Spotify, so you can switch to music and back without losing your place. The app is in German only.*

<p>
<img src="bilder/start.png" width="24%" alt="Startseite mit der laufenden Folge">
<img src="bilder/serien.png" width="24%" alt="Übersicht der Serien">
<img src="bilder/folgen.png" width="24%" alt="Neue Folgen einer Serie">
<img src="bilder/musik.png" width="24%" alt="Reiter Musik">
</p>

Serien, Titel und Cover auf den Bildern sind erfunden.

## Was sie kann

**Weiterhören**
- **Hörspiele:** merkt sich Kapitel und Position jeder Folge von selbst.
- **Musik:** merkt sich die letzten 20 Playlists und Alben mit Lied, Stelle und Zufallswiedergabe.
- **Nächste Folge:** startet auf Wunsch von selbst, wenn eine Folge zu Ende ist.
- **Immer der Reihe nach:** Die Zufallswiedergabe wird bei Hörspielen ausgeschaltet und bei Musik wieder hergestellt.

**Überblick**
- **Serien:** alle Folgen sortiert, getrennt nach Reihen und Specials.
- **Gehört:** Folgen abhaken und später einen neuen Durchlauf starten.
- **Neue Folgen:** sieht auf Wunsch einmal am Tag nach und gibt Bescheid.

**Zum Einschlafen**
- **Sleeptimer:** nach Minuten oder am Ende der Folge. In der leisen letzten Minute verlängert Pause am Kopfhörer oder Schütteln um 10 Minuten, ein leiser Ton bestätigt es.
- **Eingeschlafen?** Morgens schlägt die App die Stelle vor, an der du zuletzt sicher wach warst.

**Unterwegs und sonst**
- **Android Auto:** Hörspiele und Musik auswählen und mit einem Tipp dazwischen wechseln. Das ist noch neu.
- **Sperrbildschirm:** laufende Folge, Restzeit des Timers und Knöpfe.
- **Sichern und Wiederherstellen:** alle Hörstände und Einstellungen als Datei, etwa für ein neues Handy.

## Was du brauchst

- Android 8 oder neuer
- die Spotify-App mit **Premium**
- eine eigene, kostenlose Client-ID aus dem [Spotify-Dashboard](https://developer.spotify.com/dashboard)

Die Client-ID legst du einmal selbst an. Eine gemeinsame für alle ist nicht eingebaut.

## Installieren

1. Lade die APK unter „Releases“ herunter und öffne sie. Android fragt beim ersten Mal, ob du Apps aus dieser Quelle erlaubst. Play Protect kann warnen, weil die App nicht aus dem Play Store kommt.
2. Öffne die Einstellungen in der App und erlaube den **Benachrichtigungszugriff**. Ist der Schalter grau: App-Info öffnen, oben rechts ⋮, „Eingeschränkte Einstellungen zulassen“.
3. Stelle in der App-Info den Akku auf **Nicht eingeschränkt**.
4. Tippe im Spotify-Dashboard auf „Create app“, trage als Redirect URI `http://127.0.0.1:8898/callback` ein und kreuze „Web API“ an. Füge die Client ID in der App ein und tippe auf „Verbinden“.

### Android Auto

1. Handy-Einstellungen öffnen und nach „Android Auto“ suchen.
2. Ganz unten zehnmal auf die Version tippen und bestätigen.
3. Oben rechts auf ⋮, dann Entwicklereinstellungen.
4. „Unbekannte Quellen“ einschalten und das Handy neu verbinden.

**Resumo fehlt im Auto?** Starte das Handy einmal neu, vor allem nach einem Update der App. Prüfe sonst in den Android-Auto-Einstellungen unter „Launcher anpassen“, ob Resumo angehakt ist.

## Fehler gefunden?

[Melde ihn hier](https://github.com/IceValrock/resumo-hoerspiele/issues/new/choose), das Formular fragt nach allem Nötigen. Dafür brauchst du ein GitHub-Konto. Ideen sind dort auch willkommen. Das ist ein Hobbyprojekt, eine Antwort kann also dauern.

## Datenschutz

Keine Werbung, keine Statistik, kein eigener Server. Die App spricht nur mit Spotify. Über den Benachrichtigungszugriff liest sie, was in Spotify läuft, keine Nachrichten. Deine Hörstände liegen auf dem Handy und, falls eingeschaltet, in der Android-Sicherung deines Google-Kontos. Die Spotify-Anmeldung ist davon ausgenommen.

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
