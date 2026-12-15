# Open KVIFF

Neoficiální, lehká aplikace KVIFF.TV pro Android TV. Je psaná tak, aby plynule běžela i na pomalých televizích s Androidem 8 (ladila se na Philips TPM171E: MediaTek MT5891, 1,8 GB RAM).

Aplikace s KVIFF.TV nijak nesouvisí a nepoužívá jeho logo. Používá stejné veřejné rozhraní jako web kviff.tv.

## Co umí

- Katalog: Domů, Filmy, Kolekce, Děti, Videa zdarma. Řádky i mřížky se načítají postupně.
- Detail filmu s popisem, délkou a věkovou hranicí.
- Hledání.
- Přehrávání DASH (H.264) s hardwarovým dekodérem a adaptivní kvalitou do 1080p. Filmy z předplatného jdou přes Widevine.
- Řádek „Pokračovat ve sledování“: aplikace si pamatuje, kde jste skončili.
- Přetáčení šipkami vlevo/vpravo. Při podržení se krok zvětšuje z 10 s na 30 s a pak na 60 s.
- Titulky. Aplikace si pamatuje poslední volbu.
- Přihlášení kódem: Účet → Získat přihlašovací kód, pak kód zadáte na https://kviff.tv/pair.

## Výkon

Při ladění rychlosti platila tato pravidla:

- Klasické Views a RecyclerView, žádný Compose ani Leanback.
- Karty nemají zaoblené rohy ani stíny, protože ořez obrysu stál GPU téhle TV nejvíc času.
- Malé náhledy (544×306 JPEG) se dekódují do RGB_565 a ukládají se do diskové cache.
- Obsah obrazovek se ukládá na disk a hned po startu se zobrazí z cache. Na pozadí se pak obnoví.
- Kód je zmenšený přes R8 a má baseline profil.

Na Philips TPM171E (displej 50 Hz):

- Release APK má 1,5 MB.
- Studený start trvá 0,37–0,58 s.
- Aplikace zabere asi 24 MB paměti (PSS).
- Při procházení katalogu vychází medián vykreslení snímku na 7 ms a 15 % snímků je pomalých.
- Přehrávání běží přes OMX.MTK.VIDEO.DECODER.AVC s Widevine L1.

## Srovnání s oficiální aplikací

Měřeno 16. 12. 2026 na stejné televizi (Philips TPM171E, Android 8) proti oficiální aplikaci KVIFF.TV 3.2.4 (React Native). Obě aplikace se střídavě spustily pětkrát a pokaždé prošly stejnou trasu: z řádku „Nejnovější filmy“ dolů přes tři řádky, v každém 12× šipka doprava. Klávesy se posílaly přímo do ovladače dálkového ovládání. Čísla jsou mediány.

| | Oficiální 3.2.4 | Open KVIFF 0.1 |
|---|---|---|
| Spuštění do katalogu s obrázky | 18,1 s (12,0 s výběr profilu + 6,1 s domovská obrazovka) | 1,5 s (první obrazovka za 0,6 s) |
| Čas procesoru při startu | 37,9 s | 3,3 s |
| Paměť po startu / po procházení | 181 MB / 243 MB | 21 MB / 36 MB |
| Pomalé snímky při procházení | 98,6 % | 14,6 % |
| Doba snímku (medián / 90 % / 99 %) | 38 / 65 / 125 ms | 14 / 21 / 48 ms |
| Vykreslené snímky na stejnou trasu | 300 | 584 |
| Pomalé snímky při podržené šipce | 99–100 % (medián 48 ms) | 35 % (medián 16 ms) |
| Velikost instalace (APK) | 45 MB | 1,5 MB |

Displej běží na 50 Hz, takže snímek nad 20 ms je pro oko trhnutí. Oficiální aplikace má ve startu navíc obrazovku výběru profilu. Do času se nezapočítává, jak dlouho člověk váhá s potvrzením.

## Sestavení a instalace

Potřebujete JDK 17 a Android SDK (cestu zapište do `local.properties` jako `sdk.dir`).

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleRelease
```

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

Release se podepisuje debug klíčem, dokud v kořeni neleží `keystore.properties` s klíči `storeFile`, `storePassword`, `keyAlias` a `keyPassword`.

## Jak funguje rozhraní KVIFF.TV

Staré API `kviff.tv/api/*`, které používal Kodi doplněk, už neexistuje. Web dnes běží na platformě Tivio (Firebase projekt `tivio-production`).

| Účel | Volání |
|---|---|
| Řádky obrazovky | callable `getRowsInScreen3` v `europe-west3-tivio-production.cloudfunctions.net` |
| Další dlaždice v řádku | `getTilesInRow` s `nextPageParams` z předchozí odpovědi |
| Hledání | Algolia, aplikace `OL4UZ1QNHS`, index `videos` |
| Obsah kolekce | Algolia, index `videos_created_desc`, filtr `tagPaths` |
| Adresa streamu | callable `getSourceUrl` (`platform: "TV"`, DASH + Widevine) |
| Přihlášení | dokument v kolekci `invites` (Firestore), po spárování `signInWithCustomToken` |

Katalog, hledání a videa zdarma fungují bez přihlášení. U filmů z předplatného vrací `getSourceUrl` bez přihlášení `UNAUTHENTICATED`, takže aplikace nabídne přihlášení.

Kdyby se ID obrazovek změnila, aplikace si nové přečte z HTML stránky `kviff.tv/screens/<sekce>`.

Kód rozhraní je v `app/src/main/java/cz/openkviff/tv/api/`.

## Co zatím není ověřené

- Přihlášení kódem a přehrání filmu z předplatného (DRM licence) se zatím nezkoušelo se skutečným účtem.
