# SRT Prevajalnik GPT za Windows 10 in 11

## Namestitev

1. Na računalniku z Windows 10 ali 11 (64-bitni procesor Intel ali AMD) prenesi **SRT-Prevajalnik-GPT-1.0.0-x64.exe** iz [izdaj projekta](https://github.com/bhribe3-cell/SRT-Prevajalnik-GPT/releases/tag/windows-v1.0.0). Izdaja za Windows ima lastno številčenje. Telefonski APK ostane ločen.
2. Datoteko preveri z ukazom PowerShell `Get-FileHash .\SRT-Prevajalnik-GPT-1.0.0-x64.exe -Algorithm SHA256`. Vrednost mora biti enaka vsebini datoteke z enakim imenom in končnico **.sha256** iz iste izdaje. Če se razlikuje, namestitve ne nadaljuj. Preizkusni EXE nima podpisa Authenticode. Windows lahko prikaže opozorilo o neznanem izdajatelju.
3. Dvoklikni EXE, izberi namestitveno mapo in dokončaj čarovnika. Namestitev je za trenutnega uporabnika. Java, Python, FFmpeg, OCR in model za obnovo slike so vključeni. Dodatnega strežnika ali emulatorja Android ne potrebuješ.
4. Odpri **SRT Prevajalnik GPT** v meniju Start. Odstraniš ga v sistemskih nastavitvah pod **Aplikacije**. Pred odstranitvijo lahko v nastavitvah aplikacije izbrišeš ključ, shraniš spremembo in počistiš predpomnilnik.
5. Na Androidu uporabljaj [podpisani APK 1.15.1 ARM64](https://github.com/bhribe3-cell/SRT-Prevajalnik-GPT/releases/download/v1.15.1-preizkus-arm64/SRT-Prevajalnik-GPT-1.15.1-preizkus-arm64.apk). Android in Windows ne prenašata ključev ali nedokončanih opravil drug na drugega.

## Prva uporaba in dostopnost

Izberi barvni gumb na levi in nato **Opravilo**. V sredini so datoteke, na desni nastavitve. V obeh stolpcih se lahko pomikaš navzdol. Za več prostora povečaj okno ali premakni pregrado. **Izberi mapo** določi cilj. **Začni / nadaljuj** začne obdelavo. **Odpri rezultat** ali **Odpri mapo** prikaže izvoz. Izvirnikov aplikacija ne prepiše.

| Ukaz | Tipke |
| --- | --- |
| Izberi modul | F1 do F6 |
| Odpri datoteke | Ctrl + O |
| Nastavitve | Ctrl + vejica |
| Naslednji ali prejšnji element | Tab ali Shift + Tab |
| Izberi možnost | puščice, preslednica ali Enter |
| Zaženi | Ctrl + Enter |
| Prekliči | Esc |

Z miško klikni, na zaslonu na dotik tapni. Za sledilnik, ki podpira **Windows Eye Control**, ga najprej umeri po navodilih proizvajalca. V sistemskih nastavitvah dostopnosti omogoči upravljanje z očmi in kazalec miške. Sledilnik z lastnim programom nastavi v način miške. Če tvoj program že sproža klik ob zadržanju, v aplikaciji pusti to možnost izklopljeno. V nasprotnem primeru vklopi **Nastavitve → Klik z zadržanjem kazalca (1,5 s)**. Za ponovitev pomakni pogled z gumba in nazaj. Za sistemske izbirnike, spustne sezname in pogovorna okna uporabi klik ter tipkovnico na zaslonu v programu sledilnika. Aplikacija neposredno ne dostopa do kamere.

## Šest modulov

1. **Prevajanje in pretvorba podnapisov** podpira do 30 datotek. Izberi prevod ali lokalno pretvorbo. Za sinhronizacijo z govorom izberi video in pripadajoče podnapise. Hitra sinhronizacija analizira zvok v napravi. Napredna uporablja Whisper. Podprta sta tudi časovni zamik v milisekundah in uskladitev z referenčnimi podnapisi. Pri tej izberi najprej podnapise za popravek in nato referenco. Urejevalnik besedila shrani kopijo.
2. **Pretvorba videa v zvok ter zvoka v datoteko s podnapisi** izloči zvok ali izdela časovno usklajene podnapise. Pri filmu izberi **Govor iz filma**. Za prepis brez prevoda odstrani kljukico pri prevodu.
3. **Pretvorba videa iz URL-povezave** sprejme javno dostopno povezavo HTTPS. Izberi prenos videa, zvoka, podnapisov ali prepis govora. Višina slike je zgornja meja izbire. Program ne povečuje ločljivosti.
4. **YouTube** uporablja javno dostopne vire prek yt-dlp. Za objavljene podnapise izberi njihov jezik. Dostopnost je odvisna od strani, povezave in pravic. Uporabljaj le videe z dovoljenjem za prenos. Program ne obide prijave ali DRM.
5. **Video v zvok (samo govor)** ponuja lokalno zmanjšanje šuma in glasbene spremljave ter prepis in prevod z OpenAI. Za sintetiziran govor izberi glas, hitrost in izvoz zvoka ali videa. Rezultat vsebuje umetno ustvarjen glas. Ločevanje govora ni popolno.
6. **Zapečenje in odstranjevanje podnapisov** omogoča do 30 epizod. Dodaj videe in nato podnapise. Pri imenih z oznakama S01E02 in 1x02 program predlaga pare. Preveri jih in popravi z **Poveži ročno**. Pri zapečenju lahko izbereš lokalno sinhronizacijo, oblikovanje in predogled s FFplay. Za odstranitev vseh ločenih sledi brez ponovnega kodiranja je priporočljiv MKV. Samodejni način odstrani ločene sledi, če obstajajo, sicer poišče vrisano besedilo v spodnji polovici kadra. Za vrisane napise uporabi MI-GAN. Namesto **auto** lahko vpišeš območje v odstotkih, denimo **10,75,90,95** za levi, zgornji, desni in spodnji rob. Ročno območje pri obnovi velja za ves posnetek. OCR lahko zgreši napise ali prepozna druge znake. Obnova lahko ustvari vidne napake. Najprej preveri kratek odlomek.

SRT zanesljivo prenaša besedilo in čase. Za oblikovanje uporabi ASS. Pri pretvorbi se lahko izgubijo oblikovanje, položaji ali posebni učinki. SCC in STL imata omejen nabor znakov. Za slikovni par SUB/IDX izberi datoteko IDX in pusti SUB v isti mapi. Pri veliki količini slikovnih podnapisov je OCR počasnejši. Besedilni vhod je omejen na 32 MB, neposredno urejanje na 8 MB.

## Datoteke, oblak, plačila in posodobitve

- Največ 25.000.000.000 bajtov na vhodni video. Do 30 datotek se obdeluje zaporedoma. Uporabi disk NTFS ali exFAT s prostorom za začasne datoteke, rezultat in po potrebi ZIP. Datoteke se berejo po delih. Za dolg film je lahko potrebnih več deset GB prostega prostora na sistemskem disku. Začasno onemogoči spanje računalnika med dolgim opravilom.
- Namesti uradni **Google Drive za namizje**, **OneDrive** oziroma **pCloud Drive**, se prijavi in v Raziskovalcu preveri, da imaš dovoljenje za branje in pisanje. Izberi **Odpri iz oblaka** ali **Shrani v oblak**, ponudnika in njegovo mapo. Videe po možnosti pripravi za delo brez povezave. Končno nalaganje in njegov napredek upravlja ponudnikov odjemalec. Počakaj na njegovo potrditev sinhronizacije.
- V **Nastavitvah** vnesi svoj ključ OpenAI API, preveri povezavo, izberi dostopen model in potrdi. Ključ varuje Windows DPAPI za trenutnega uporabnika. Dostop do seznama modelov še ne zagotavlja združljivosti vsakega modela. API se plačuje ločeno. Pri prepisu aplikacija pošilja zvočne odseke, pri prevajanju in sintezi besedilo. Ocena cene prevoda je približna in ne vključuje prepisovanja ali sinteze.
- Po prekinitvi v istem oknu pusti enake datoteke in nastavitve ter uporabi **Začni / nadaljuj**. Uspešni odseki prepisa, prevoda in govora se shranjujejo lokalno v **%LOCALAPPDATA%\SRT-Prevajalnik\cache**. Vsebina predpomnilnika ni šifrirana. Po ponovnem zagonu znova izberi datoteke. Zadnja nedokončana zahteva se lahko ponovi in zaračuna. Kodiranje videa se za prekinjeno epizodo začne od začetka.
- **Samodejne posodobitve** ob zagonu preverijo izdaje Windows v javnem repozitoriju in prenesejo novejši EXE. Po preverjanju SHA-256 namestitev potrdiš. Pred potrditvijo shrani delo. Možnost lahko izklopiš in izbereš **Preveri posodobitve**.

## Izdelava

Windows x64, Temurin JDK 21, Python 3.12 x64, Visual Studio Build Tools z orodji C++ x64 in Inno Setup 6. V čistem delovnem imeniku iz korena projekta zaženi `python desktop/prepare.py`, v PowerShellu pa po vrsti `./desktop/kit.ps1`, `./desktop/check.ps1` in `./desktop/package.ps1`. Preizkus namestitve in odstranitve je namenjen čistemu izvajalniku GitHub Actions. Ne zaganjaj ga na računalniku z obstoječo namestitvijo. Preverjanje omrežja potrebuje dostop do javnega vzorčnega videa projekta.

Skupna izvorna koda Java je v **app/src/main/java**. Skript prepare.py za namizno izdajo izbere neodvisne razrede in pri razredih, ki uporabljajo Androidove vmesnike, zamenja le ustrezne dele. FFmpeg, Java, Python in pripadajoče knjižnice imajo lastne licence. Modeli in obvestila o njih so v **app/assets/licenses** v namestitveni mapi.
