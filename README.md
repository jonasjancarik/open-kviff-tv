# Open KVIFF

Neoficiální, lehká aplikace KVIFF.TV pro Android TV. Používá stejné veřejné rozhraní jako web kviff.tv a je psaná tak, aby plynule běžela i na pomalých televizích s Androidem 8 (ladila se na Philips TPM171E: MediaTek MT5891, 1,8 GB RAM). Na takové televizi je katalog na obrazovce za 2 s a při procházení se trhá zhruba třetina snímků místo téměř všech, viz [srovnání](#srovnání-s-oficiální-aplikací).

<table>
<tr>
<td width="50%"><img src="docs/screenshots/home.jpg" alt="Domovská obrazovka"><br>Domů</td>
<td width="50%"><img src="docs/screenshots/menu.jpg" alt="Menu se sekcemi nad mřížkou filmů"><br>Menu a sekce Filmy</td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/detail.jpg" alt="Detail filmu Mulholland Drive s podobnými filmy"><br>Detail filmu</td>
<td width="50%"><img src="docs/screenshots/actors.jpg" alt="Záložka Herci v detailu filmu"><br>Herci</td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/search.jpg" alt="Výsledky hledání"><br>Hledání</td>
<td width="50%"><img src="docs/screenshots/card-menu.jpg" alt="Nabídka po podržení OK na plakátu"><br>Nabídka po podržení OK na plakátu</td>
</tr>
</table>

## Instalace

Aplikace není v Google Play. Stáhni APK z [vydání na GitHubu](https://github.com/jonasjancarik/open-kviff-tv/releases) a nainstaluj ho přes `adb install`, nebo ho do televize dostaň přes USB disk či aplikaci typu Downloader. Novější verze pak aplikace nabízí sama (nejvýš jednou denně) a stáhne je až po potvrzení. Poprvé je k tomu potřeba v nastavení televize povolit, aby Open KVIFF smělo instalovat aplikace.

Katalog, hledání a videa zdarma fungují bez přihlášení. Filmy z předplatného potřebují účet KVIFF.TV s předplatným: v aplikaci zvol Účet → Získat přihlašovací kód a kód zadej na https://kviff.tv/pair.

## Oproti oficiální aplikaci

Vzhled i ovládání jsou podobné oficiální aplikaci a po přihlášení sdílí s účtem seznam „Chci vidět“ i rozkoukané filmy. Liší se v tomhle:

Navíc:

- Je mnohem rychlejší a zabere zlomek paměti, viz [srovnání](#srovnání-s-oficiální-aplikací).
- Profil se vybírá jednou na obrazovce Účet, ne při každém spuštění.
- Sekce Filmy se všemi filmy v jedné mřížce.
- Podržením OK na plakátu jde film odebrat z „Rozkoukaných“ nebo přidat do „Chci vidět“. Odebrání platí jen v této televizi, protože KVIFF.TV neumí položku z historie účtu smazat.

Chybí:

- Nákup a správa předplatného. Předplatné je potřeba zařídit na kviff.tv.
- Není v Google Play, takže se instaluje ručně (viz výše).

Výběr profilu je hotový, ale vyzkoušený byl zatím jen účet s jedním profilem.

## Srovnání s oficiální aplikací

Měřeno 16. 12. 2026 na stejné televizi (Philips TPM171E, Android 8) proti oficiální aplikaci KVIFF.TV 3.2.4 (React Native). Obě aplikace se pětkrát spustily a pokaždé prošly stejnou trasu: z řádku „Nejnovější filmy“ dolů přes tři řádky, v každém 12× šipka doprava, a pak podržené šipky do všech čtyř směrů. Klávesy se posílaly přímo do ovladače dálkového ovládání. Čísla jsou mediány.

| | Oficiální 3.2.4 | Open KVIFF, vzhled jako oficiální | Open KVIFF, předchozí jednoduchý vzhled |
|---|---|---|---|
| Spuštění do katalogu s obrázky | 18,1 s (12,0 s výběr profilu + 6,1 s domovská obrazovka) | 2,1 s | 1,7 s |
| Čas procesoru při startu | 37,9 s | 3,1 s | 3,4 s |
| Paměť po startu / po procházení | 181 MB / 243 MB | 28 MB / 36 MB | 22 MB / 33 MB |
| Pomalé snímky při procházení | 98,6 % | 39 % | 26 % |
| Doba snímku (medián / 90 % / 99 %) | 38 / 65 / 125 ms | 16 / 31 / 61 ms | 15 / 27 / 48 ms |
| Vykreslené snímky na stejnou trasu | 300 | 399 | 386 |
| Pomalé snímky při podržených šipkách | 99–100 % (medián 48 ms) | 41 % (medián 16 ms) | 38 % (medián 16 ms) |
| Velikost instalace (APK) | 45 MB | 1,6 MB | 1,5 MB |

Displej běží na 50 Hz, takže snímek nad 20 ms je pro oko trhnutí. Oficiální aplikace má ve startu navíc obrazovku výběru profilu. Do času se nezapočítává, jak dlouho člověk váhá s potvrzením. Nový vzhled prochází stejné řádky jako oficiální aplikace, včetně širokých bannerů. Předchozí jednoduchý vzhled je kreslil jako běžné řádky karet. U oficiální aplikace se podržená šipka ve 3 z 5 kol dostala do bočního menu, proto ten řádek bere jen kola, kde se katalog opravdu posouval.

## Jak je udělaná rychlost

Při ladění rychlosti platila tato pravidla:

- Klasické Views a RecyclerView, žádný Compose ani Leanback.
- Zaoblené rohy karet kreslí maska ze čtyř malých sdílených bitmap přes plakát. Ořez obrysem, předpočítané rohy i shader stojí na této TV stejně (asi 6 ms GPU na celou obrazovku), ale maska má vyhlazené hrany a nezatěžuje dekódování.
- Náhledy se dekódují přesně na velikost karty do RGB_565, na dvou vláknech s nízkou prioritou, a ukládají se do diskové cache.
- Šipka doleva a doprava vždy přejde na sousední kartu. Když ji podržené tlačítko předběhne, fokus počká, místo aby odskočil do menu.
- Při podržené šipce se zpracuje nejvýš jeden posun za 80 ms, aby TV stíhala vykreslovat.
- Obsah obrazovek se ukládá na disk a hned po startu se zobrazí z cache. Na pozadí se pak obnoví.
- Pozadí za velkým obrazem, bannery a detail mají ztmavení a přechody vpečené do bitmapy už při dekódování. Na obrazovce se tak kreslí jedna obyčejná bitmapa místo obrázku a vrstev přechodů. Pozadí domovské obrazovky má poloviční rozlišení a po sjetí k řádkům se přestane kreslit úplně.
- Menu se otevírá bez animace: jen se ukážou popisky a jeden přechod. Šipka doleva z katalogu vede vždy na aktuální sekci.
- Okno detailu je neprůhledné, takže se pod ním nepřekresluje katalog.
- Nadpisy a tlačítka používají písmo Archivo v rozšířené šířce (licence SIL OFL, viz `third_party/archivo`). Je ořezané na znaky češtiny a má 30 kB. Oficiální aplikace používá placené písmo GT America, to tu není.
- Kód je zmenšený přes R8 a má baseline profil.

Na Philips TPM171E (displej 50 Hz):

- Release APK má 1,6 MB.
- Katalog i s obrázky a velkým obrazem nahoře je na obrazovce za 1,9–2,4 s od spuštění.
- Aplikace zabere 25–36 MB paměti (PSS).
- Podržená šipka doleva nebo doprava běží kolem 49 snímků/s, pomalých snímků je 8–43 %. Podržená šipka dolů má 33–42 % pomalých snímků, nahoru 27–43 %.
- Přehrávání běží přes OMX.MTK.VIDEO.DECODER.AVC s Widevine L1.

Vzhled podle oficiální aplikace něco stojí. Proti předchozí jednodušší verzi (horní lišta, bez velkého obrazu a bannerů; naposledy v commitu [f454d1d](https://github.com/jonasjancarik/open-kviff-tv/tree/f454d1d)) stouply pomalé snímky při procházení z 26 % na 39 %. Bannery a velký obraz za to nemůžou: zkušební verze, která je kreslila jako běžné řádky karet, měla 37 %, a to je v mezích rozptylu mezi jednotlivými běhy (25–41 %). Skutečná příčina se zvlášť neměřila. Nejpravděpodobněji jde o rozvržení: řádky teď zabírají celou výšku obrazovky místo místa pod horní lištou, takže je naráz vidět víc plakátů. Úspory při kreslení (pod velkým obrazem se nekreslí barva pozadí, bannery mají poloviční rozlišení) snížily podíl ze 43 % na 39 %, i to je ale v mezích rozptylu.

## Sestavení

Potřebujete JDK 17 a Android SDK (cestu zapište do `local.properties` jako `sdk.dir`).

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleRelease
```

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

Release se podepisuje debug klíčem, dokud v kořeni neleží `keystore.properties` s klíči `storeFile`, `storePassword`, `keyAlias` a `keyPassword`.

Ikonu a banner pro spouštěč kreslí `tools/make_icons.py` (potřebuje Pillow) přímo do `app/src/main/res`.

Android přijme aktualizaci jen podepsanou stejným klíčem jako nainstalovaná aplikace, takže aplikaci sestavenou vlastním klíčem aktualizujte vlastními sestaveními. Nové vydání potřebuje vyšší `versionName` (a `versionCode`) v `app/build.gradle.kts` a jako přílohu jeden soubor `.apk`.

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
| Herci | Algolia, index `tags`, hromadné čtení štítků filmu (`*/objects`); herci mají typ `globalTagTypes/o3bkScX5GkTONI4AOC3J` (`actor`) |
| Detail filmu | dokument `videos/<id>` (Firestore, stačí API klíč): `year`, `sublabel` (žánr), `pgRating`, délka v `profiles`, propojená videa v `linkedVideos` (`TRAILER`, `RECOMMENDED`, `BONUS`) |
| Chci vidět a Rozkoukané | čtení dokumentu `users/<tivioUserId>` (ID je v tokenu), pole `favorites` a `watchHistory`; zápis přes callable `updateFavorites` a `addWatchPosition` |

Seznamy v účtu jsou rozdělené podle profilů. Aplikace používá profil vybraný na obrazovce Účet, dokud ho nikdo nevybere, tak první profil účtu. Při prvním přihlášení nahraje do účtu i to, co si televize pamatovala z doby bez přihlášení. Po odhlášení oba seznamy z televize smaže.

Katalog, hledání a videa zdarma fungují bez přihlášení. Bez přihlášení se přehrává přes anonymní účet, jaký si zakládá i web. U filmů z předplatného pak `getSourceUrl` vrací `PERMISSION_DENIED` (film není zaplacený), bez jakéhokoli účtu `UNAUTHENTICATED`. V obou případech aplikace nabídne přihlášení.

Některé filmy (třeba Fjord) v předplatném nejsou a dají se jen půjčit. V záznamu filmu (`videos/<id>`, pole `monetizations`) mají ceny půjčení a jen skryté „Partnerské předplatné“, ne měsíční ani roční. Aplikace u nich v detailu ukáže cenu a při přehrání vysvětlí, že film je potřeba půjčit na kviff.tv. V aplikaci se platit nedá. Bannery na úvodní obrazovce filmy pouštějí rovnou, takže u filmu jen k půjčení místo toho napíšou, že není v předplatném, a tlačítko otevře detail. Které filmy to jsou, se dá poznat už z řad úvodní obrazovky (`getRowsInScreen3` vrací u každé dlaždice seznam plateb bez cen). Vyhledávací index Algolia to nepozná: `monetizationAccessIds` je u všech záznamů `false`. Plakáty z řad a mřížek (úvodní obrazovka, Filmy, Kolekce, Děti) proto mají cedulku „Jen k půjčení“. K tomu stačí jednou přečíst pár společných záznamů o platbách, ne každý film zvlášť. Plakáty z vyhledávání, z obsahu kolekcí, z podobných filmů a z řad Rozkoukané a Chci vidět se načítají z Algolie, takže cedulku nemají.

Festivalové klipy, trailery a besedy se často jmenují stejně jako film a mají i stejný obrázek. Algolia u filmů uvádí ČSFD id (`externals.csfdId`), ostatní videa ho nemají. Plakáty z vyhledávání, z obsahu kolekcí, z bonusů a z řad Rozkoukané a Chci vidět proto u těchto videí mají cedulku „Video“ s délkou. Řady obrazovek tenhle údaj nevracejí, takže plakáty z nich cedulku nemají.

ID obrazovek jsou zapsaná v `MainActivity.kt`. Kdyby přestala platit, aplikace je zkusí najít v HTML stránky `kviff.tv/screens/<sekce>`, nový web z prosince 2026 je tam ale už neuvádí. Při změně je proto potřeba nová ID do kódu zapsat ručně.

Kód rozhraní je v `app/src/main/java/cz/openkviff/tv/api/`.

## Licence

Kód je pod licencí MIT (soubor `LICENSE`). Písmo Archivo v `app/src/main/res/font` má vlastní licenci SIL Open Font License 1.1 (`third_party/archivo/OFL.txt`).
