# R8 / ProGuard -säännöt Numeron Vuorovahdille
# Natiivi AndroidKeyStore + AES-GCM -salaus ei vaadi ulkoisia Tink-ohituksia.

# WorkManager tallentaa luokkanimen SQLite-kantaan sovelluspäivitysten yli
-keep class fi.numeron.vuorovahti.BackgroundSyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# JSON-tallennuksessa ja savedInstanceStatessa valueOf()-kutsulla luettavat enumit
-keep enum fi.numeron.vuorovahti.ChangeType { *; }
-keep enum fi.numeron.vuorovahti.MainActivity$Tab { *; }
