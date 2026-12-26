# Dokkan EZA Helper

App Android per automatizzare, tramite OCR e un servizio di Accessibilità, i tap ripetitivi nelle schermate EZA di **Dragon Ball Z Dokkan Battle**. L’app mostra un dock flottante per avviare, mettere in pausa e scegliere una sequenza.

> Progetto personale e non ufficiale, non affiliato a Bandai Namco. L’automazione può effettuare tap indesiderati: controllare sempre la schermata e usare l’app nel rispetto dei termini del gioco.

## Funzionalità

- Riconoscimento del testo sullo schermo tramite ML Kit Text Recognition.
- Sequenza EZA integrata: **Fight → Start → Bonus Dragon Stone → OK ricompense → OK richiesta amico → Go to the next level**.
- Dock flottante per avviare/arrestare l’automazione, mettere in pausa/riprendere e selezionare la sequenza.
- Creazione, modifica, riordino e rimozione di sequenze personalizzate; i dati sono salvati localmente.
- Pressione prolungata sul dock e trascinamento sulla X per chiudere il servizio e rimuovere il dock.
- Marker dei tap e log diagnostici visibili solo nella build debug.

## Requisiti

- Android Studio con supporto al plugin Android Gradle usato dal progetto.
- JDK 17 per Gradle e Android SDK Platform 36 (il progetto richiede API 36.1).
- Android 7.0 (API 24) o successivo; la cattura dello schermo per OCR richiede Android 11 (API 30) o successivo.

## Avvio sul dispositivo

1. Aprire il progetto in Android Studio e attendere la sincronizzazione Gradle.
2. Collegare il dispositivo e abilitare **Opzioni sviluppatore → Debug USB** (oppure usare un emulatore).
3. Avviare l’app dalla configurazione `app` di Android Studio, oppure compilare e installare la variante debug:

   ```bash
   ./gradlew :app:installDebug
   ```

4. Nell’app aprire le impostazioni di Accessibilità, abilitare **Dokkan EZA Helper** e confermare gli avvisi di Android.
5. Se richiesto, autorizzare la cattura dello schermo. Portare il gioco in primo piano e usare il dock per scegliere la sequenza e avviare l’automazione.

I nomi dei menu di sistema possono variare tra produttori. Per fermare il ciclo usare il pulsante del dock; la pausa conserva il passo corrente.

## Compilazione

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Gli APK si trovano in `app/build/outputs/apk/`. La variante release generata dalla configurazione attuale è **unsigned**: per installarla direttamente va firmata con un keystore. Non usare un keystore di debug per pubblicare una release; per distribuzione o Play Store creare e proteggere un keystore di release.

## Privacy e permessi

Per riconoscere le schermate l’app acquisisce immagini dello schermo tramite il servizio di Accessibilità e le passa al riconoscitore OCR. Il codice dell’app non salva le schermate su file né le invia a un server. Abilitare il servizio solo se si comprendono i privilegi concessi: Android consente al servizio di leggere lo schermo ed eseguire gesti.

## Struttura

- `app/src/main/java/.../AutoTapService.kt`: dock, servizio di Accessibilità, cattura schermo, OCR e sequenza automatica.
- `app/src/main/java/.../SequenceRepository.kt`: modello e persistenza locale delle sequenze.
- `app/src/main/java/.../SequenceActivity.kt`: gestione delle sequenze personalizzate.
- `app/src/main/res/`: interfaccia, tema e icone.

