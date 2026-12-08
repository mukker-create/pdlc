# PDLC — Play, Dance, Listen, Chill

Android TV / Google TV-app die je eigen muziekvideo's willekeurig afspeelt.
Gebruikt de VLC-speler (libVLC): vrijwel elk formaat werkt (MP4, MKV, AVI/DivX, WMV, MOV, FLV, MPG, AC3, DTS…) en het volume wordt automatisch gelijkgetrokken.

## APK bouwen
1. Maak een nieuwe (openbare) GitHub-repo en upload de inhoud van deze map, inclusief de map `.github`.
2. GitHub Actions bouwt de APK automatisch (tabblad **Actions**, ±3 minuten).
3. De APK staat daarna op:
   `https://github.com/<jouw-naam>/<repo>/releases/download/latest/PDLC.apk`

## Installeren op Google TV
1. Instellingen → Systeem → Over → tik 7× op *Build van Android TV-besturingssysteem* (ontwikkelaarsmodus).
2. Installeer **Downloader** (AFTVnews) uit de Play Store.
3. Instellingen → Apps → Beveiliging en beperkingen → Onbekende bronnen → Downloader aan.
4. Open Downloader, voer de APK-link in en installeer.

## Map kiezen (retro startscherm)
Bij het openen zie je een mappenkiezer:
- **▶ Laatste map afspelen** staat bovenaan, zodat je met één druk op OK verder kunt.
- Kies anders *Interne opslag* of je *USB-stick*, blader naar je map en kies **▶ Deze map afspelen**. Submappen worden meegenomen.
- Tip: noem bestanden `Artiest - Titel.ext`, dat wordt in beeld getoond.

## Genre-kanalen
PDLC zoekt per artiest het genre op bij MusicBrainz (gratis, geen account nodig) en onthoudt dat op de TV.
In het startscherm verschijnen dan kanalen als **♫ KANAAL ROCK (412)**.
- Werkt op basis van de artiest in de bestandsnaam: `Artiest - Titel.mp4`.
- MusicBrainz staat 1 zoekopdracht per seconde toe: de eerste keer duurt het dus even (± 1 min per 55 artiesten). Je kunt intussen gewoon kijken.
- Geen internet? Dan gaat het opzoeken de volgende keer verder.

## Bediening
| Knop | Afspelen | Mappenkiezer |
|---|---|---|
| Rechts / Volgende | volgende clip | – |
| Links / Vorige | vorige clip | map omhoog |
| OK / Play-Pause | pauze / verder | openen / kiezen |
| Omhoog / Omlaag | titel tonen | door de lijst |
| Terug / Menu | mappenkiezer openen | map omhoog / afsluiten |
