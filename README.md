# Studio Familiare

App Android per raccogliere i materiali di uno studio familiare o di una conversazione biblica.

## Installazione

Su Android, scarica [Studio-Familiare.zip](https://raw.githubusercontent.com/francescoautore/Studio-Familiare/main/Studio-Familiare.zip), aprilo in **Archivio → Download** ed estrai il file. Tocca quindi l’APK estratto per avviare l’installazione.

Scarica [Studio-Familiare.apk](https://raw.githubusercontent.com/francescoautore/Studio-Familiare/main/Studio-Familiare.apk) sul telefono e aprilo per installarlo. Versione 1.0, per Android 6.0 e successivi.

Da un social, dalla Galleria o da un'altra app, scegli **Condividi → Studio Familiare**. Puoi aggiungere un titolo prima di salvare. Nella lista puoi aprire, cercare, rinominare, aggiungere ai preferiti o eliminare i materiali. Usa **+** per incollare un testo o un link, oppure importare foto, screenshot e video. I link JW compatibili si aprono con JW Library, quando disponibile. L'archivio è locale al telefono.

## Compilazione

Apri il progetto in Android Studio con Android SDK 34, JDK 17 e Gradle 8.7. Da terminale, con Gradle configurato localmente:

```sh
gradle :app:assembleDebug
```
