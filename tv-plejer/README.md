# TV plejer

Jednostavan YouTube plejer za stare Android TV box-ove (Android 4.4 i noviji).

- Pretraga i puštanje snimaka na televizoru
- Izbor jezika zvuka (npr. srpska sinhronizacija): taster **MENU** na daljinskom
- Daljinski na telefonu: u pregledaču na telefonu otvorite adresu koja piše na TV-u (npr. `http://192.168.1.8:8080`)

## Kako se pravi APK

GitHub sam pravi APK posle svake promene (kartica **Actions** → „Napravi APK“).
Kad se završi zelenom kvačicom, otvorite taj prolaz i dole kod **Artifacts** preuzmite **TvPlejer-apk**.
U preuzetom ZIP-u je fajl `app-debug.apk`: prebacite ga na USB i instalirajte na TV box.

## Korišćeni projekti

- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPLv3)
- [ExoPlayer](https://github.com/google/ExoPlayer)
- [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd)
- [Conscrypt](https://github.com/google/conscrypt)
