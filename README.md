# Alba di caccia

Gioco di caccia 3D per Android. Funziona senza internet.

Ultima versione: https://github.com/designer1974/alba-di-caccia/releases/latest/download/AlbaDiCaccia.apk

- `assets/gioco/` è il gioco (HTML e Three.js 0.160): si modifica qui.
- `app/` è l'app Android: schermo intero, vibrazione, tasto Indietro, aggiornamenti.

A ogni modifica su `main` GitHub pubblica un APK nuovo e l'app lo propone all'avvio.
La chiave in `.github/test-signing.keystore` è pubblica: per il Play Store ne serve una privata.
