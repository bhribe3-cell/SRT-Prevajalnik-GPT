# SRT Prevajalnik GPT – Android in Windows x64

**[Namestitev za Windows 10 in 11](desktop/README.md)** · [Izdaje](https://github.com/bhribe3-cell/SRT-Prevajalnik-GPT/releases)

## Android

Android aplikacija za prevajanje podnapisov in ustvarjanje podnapisov iz filmov. Podpira Android 13 ali novejši, vključno s Samsung Galaxy A57. Lasten strežnik ni potreben: uporabljaš svoj ključ OpenAI API.

**[Prenesi podpisani APK 1.15.1 za ARM64 (preizkus)](https://github.com/bhribe3-cell/SRT-Prevajalnik-GPT/releases/download/v1.15.1-preizkus-arm64/SRT-Prevajalnik-GPT-1.15.1-preizkus-arm64.apk)**

Na začetnem zaslonu izberi opravilo. Stikalo **Temni način** spremeni videz vseh zaslonov. Med obdelavo se lahko vrneš na začetni zaslon.

- **AI-sinhronizacija in urejanje podnapisov** uskladi obstoječe podnapise z govorom ali drugo datoteko. Omogoča tudi ročne popravke, predogled, skupne sloge, izvoz in vžig v nov MP4.
- **Prevajanje in pretvorba podnapisov** ima dve čakalni vrsti. **Prevod podnapisov** shrani izvorni in ciljni jezik ob dodajanju vsake datoteke. **Pretvorba podnapisov** dela na telefonu brez ključa API. Izberi obliko vsake datoteke posebej ali uporabi isto obliko in velikost za celotno vrsto. Vsaka vrsta sprejme do 30 datotek, par IDX in SUB šteje kot ena. Rezultate lahko shraniš posamično, v mapo ali v skupni ZIP.
- **AI API ključ (AI API Key)** odpre nastavitve za ključ in model. Po shranjevanju ključa in ob ponovnem odprtju nastavitev aplikacija osveži seznam modelov za račun. **Preveri ključ in povezavo** to naredi ročno. **Preizkusi prevod z izbranim modelom** pošlje en kratek plačljiv primer v Responses API. Preveri tudi, ali model vrne veljaven strukturiran prevod. Če račun prikazuje več navedenih modelov GPT-6, lahko z gumbom **Preizkusi dostopne modele GPT-6** pošlješ en plačljiv primer vsakemu od njih in pregledaš rezultate.
- Modri gumb **Pretvorba videa v zvok ter zvoka v datoteko s podnapisi** odpre **Video v zvok** in **Zvok v podnapise**. Prvi sklop pretvori prvo zvočno sled videa do 25 GB v MP3, M4A, zvočni MP4, AAC, WAV, FLAC, OGG Vorbis, WMA, Opus ali AC3. Izločanje govora uporabi nevronsko zmanjšanje šuma in filter ponavljajoče se glasbene spremljave. Drugi sklop sprejme do 30 zvočnih datotek, po odsekih prepozna govor in uporabi izbrana jezika. Rezultate lahko urediš ter večkrat izvoziš posamično, v mapo ali ZIP. Za slikovni SUP in DVD SUB/IDX izberi tudi velikost pisave.
- **Pretvorba videa iz URL-povezave** odpre prenos in pretvorbo javno dostopnega videa. Gumb **Filmi iz naprave in oblaka** sprejme do 30 filmov iz naprave ali oblaka, vsak do 25 GB. Pred dodajanjem nastavi izvorni jezik ali samodejno zaznavo, nato ciljni jezik ali **Izvirni govor brez prevoda**. Z možnostjo **Jezik in oblika** spremeni cilj ali obliko posameznega filma. Shraniš lahko datoteko, mapo ali ZIP. Če si pred posodobitvijo že začel prevod, ga najdeš pod **Odpri prejšnje opravilo**.
- **YouTube Convert** za dovoljeni video najprej poišče ustrezno objavljeno podnapisno sled. Kadar je ne najde, poskusi prepisati dostopen zvok. Izvoziš lahko SRT, zvok M4A ali dostopen film MP4. Dostop omejuje YouTube.

- **Video v zvok (samo govor)** sprejme film ali zvočno datoteko. Na telefonu poudari dialog, z nevronskim filtrom zmanjša šum in s primerjavo ponavljajočih se zvočnih vzorcev oslabi glasbeno spremljavo. Kakovost ločevanja je odvisna od posnetka, zlasti kadar se glas in glasba prekrivata. Izvirni govor lahko izvoziš brez ključa API. Za prepis aplikacija uporabi izvirno sled, da filtriranje tišjih glasov ne vpliva na prepoznavo. Prevedeni govor lahko poslušaš in izvoziš kot MP3, M4A, WAV ali kot nov sinhroniziran MP4. Izbereš lahko umetni glas in hitrost. Časovno usklajeni način ohrani začetek vsakega dialoga ter daljšo repliko pospeši, da se konča pravočasno.

V vseh modulih za podnapise lahko izbereš med štirimi velikostmi. Sprememba je vidna v predogledu in se shrani za naslednje opravilo. Izvoz ASS zapiše velikost in slog. Pri izvozu SRT velikost določi predvajalnik. V modulih **Prevajanje in pretvorba podnapisov**, **YouTube Convert** in **Video v zvok (samo govor)** lahko z ukazom **Zapeči podnapise v film** shraniš novo datoteko MP4 z izbrano velikostjo.

Na začetnem zaslonu tapni **Jezik aplikacije**. Android shrani izbiro za naslednji zagon. Vmesnik podpira slovenščino, angleščino, nemščino, francoščino, bosanščino, španščino in italijanščino. Jezik vira in prevoda izbereš posebej za vsako opravilo.

V modulih za prevajanje pred izbiro nove datoteke ali povezave nastavi izvorni in ciljni jezik. Privzeti izbiri sta **Samodejno zaznaj** in **Slovenščina**. Na voljo so angleščina, nemščina, francoščina, španščina, katalonščina, italijanščina, bosanščina, hrvaščina, srbščina, slovenščina, ruščina, ukrajinščina in kitajščina. Za prepis v izvornem jeziku izberi isti jezik na obeh seznamih. Aplikacija v tem primeru uporabi prepis neposredno. Prepoznavanje govora uporablja OpenAI API.

Različica 1.2.0 za prenos uporablja Androidovo knjižnico youtubedl-android 0.18.1 in uradni [yt-dlp 2026.11.23](https://github.com/yt-dlp/yt-dlp/releases/tag/2026.11.23). Datoteka `app/src/main/res/raw/ytdlp` je izdani program `yt-dlp` s SHA-256 `e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256`.

Naenkrat se izvaja eno opravilo: če je dejaven drug modul, počakaj ali tam tapni **Ustavi**. Pri filmskih zavihkih preveri rezultat in časovno usklajenost. Podprti so formati, ki jih telefon zna prebrati in dekodirati. Dolgi filmi zahtevajo veliko zahtev API-ja in lahko povzročijo znatne stroške; modul Convert Video to SRT prikaže število zvočnih odsekov. Začasni napredek se shrani in ga je mogoče nadaljevati, vendar zadnja nedokončana zahteva lahko nastane ponovno. Med delom izvorne datoteke ne spreminjaj. Film ostane na telefonu, zvočni odseki pa se pošljejo OpenAI. Nov prepis govora uporablja model `gpt-4o-transcribe-diarize`, ki mora biti dostopen tvojemu računu API. Prej začeto govorno opravilo nadaljuje po starem postopku z modelom `gpt-transcribe`.

## Uporaba

1. Namesti podpisani APK na telefon. Ob namestitvi po potrebi dovoli nameščanje aplikacij za brskalnik oziroma upravitelja datotek, s katerim si odprl APK.
2. Za prevajanje odpri **AI API ključ (AI API Key)** in shrani svoj ključ. Po želji preveri povezavo in izberi model. Privzeti je `gpt-4.1-mini`.
3. V modulu **Prevajanje in pretvorba podnapisov** izberi prevod ali pretvorbo. Nastavi jezika oziroma obliki, nato tapni **Izberi datoteke podnapisov (do 30)**. Z gumbom **Dodaj datoteke** lahko razširiš isti izbor.
4. Izberi posamezno datoteko ali zaženi vse. **Ustavi** prekine opravilo. Po prekinitvi znova tapni **Prevedi vse** ali **Pretvori vse**. Potrjeni prevodi in zaključene datoteke se shranjujejo na telefonu. Če je bila zahteva API ob prekinitvi še odprta, se lahko ponovi.
5. Z gumbom ob dokončani datoteki shraniš posamezen rezultat. **Shrani vse v mapo** in **Shrani vse kot ZIP** vključita dokončane datoteke. Posamični izvoz para IDX/SUB ponudi ZIP z obema datotekama.

### Oblike podnapisov in omejitve

Podprti so SRT, Blu-ray SUP (PGS), ASS, SSA, WebVTT, DVD VobSub (skupaj izberi IDX in SUB), SBV, TTML, STL in TXT. Pri uvozu vklopi samodejno zaznavo ali v pretvorniku izberi izvorno obliko. Pri slikovnih datotekah FFmpeg prebere prikazne čase, Tesseract prepozna besedilo, izvoz SUP pa ustvari podnapisne slike. Kakovost OCR je odvisna od čitljivosti izvirnika. Pri večjezični datoteki IDX aplikacija za OCR uporabi prvo podnapisno sled.

TXT brez časov dobi tri sekunde za vsako neprazno vrstico. Izvoz TXT vsebuje samo besedilo. SRT ohrani svoje številčenje. ASS in VTT pri izvozu v isto obliko ohranita izvirne sloge oziroma nastavitve položaja. Spruce STL se bere pri 25 sličicah na sekundo. Binarni EBU STL podpira 25 ali 30 sličic na sekundo in znake svojega nabora. Pri nepodprtem znaku izberi UTF-8 SRT ali ASS. Za TTML so podprti vzporedni časovni intervali s koncem ali trajanjem. Pri pretvorbi se lahko izgubijo animacije, položaji ali slogi, ki jih ciljna oblika ne podpira. Pri slikovnem izvozu se besedilo ponovno izriše z izbrano velikostjo. Besedilne datoteke so omejene na 8 MiB, posamezna vhodna slikovna datoteka na 512 MiB. Za arhiviranje je na voljo ZIP, združljiv z WinRAR. Projekt nima licenciranega zapisovalnika RAR.

### Pretvorba videa iz URL-povezave

Prilepi povezavo HTTPS do videa, za katerega imaš dovoljenje za prenos, in izberi **Pridobi video**. Pri neposrednih povezavah aplikacija prebere podatke o datoteki. Pri spletnih straneh poišče razpoložljive različice s priloženim yt-dlp. Ponudi izvirno kakovost in ločljivosti, ki jih objavi vir. Ko ponudnik ne objavi točne velikosti, se ocena označi z ≈. Podpira neposredne prenose, ločene slikovne in zvočne sledi ter nezaščitene zaključene tokove HLS in DASH s podprtimi segmenti. Prenosi v živo, DRM, plačljive ali zasebne vsebine s prijavo in nekontinuirani seznami HLS niso podprti. Ponudnik lahko povezavo umakne ali spremeni.

**Vir podnapisov** omogoča uporabo objavljenih ali vgrajenih podnapisov, prepis govora ali dodajanje do 30 lastnih datotek. Pri samodejni izbiri modul uporabi prepis govora, če ne najde ustrezne podnapisne sledi. Za prepis ali prevod uporablja obstoječi ključ OpenAI API. Sam prenos, pretvorba videa in lokalni izvoz dodanih podnapisov delujejo brez ključa. Za izvoz v jeziku vira izklopi **Prevedi podnapise**.

Pri izvozu izberi želene rezultate. Vsaka izbrana video različica dobi svojo datoteko. Izvirnik uporabi najvišjo dostopno kakovost in ohrani slikovno in zvočne sledi. Že vrisani napisi so del slike. Vžig uporabi prvo izbrano sled. MKV omogoča izbirne sledi s slogom ASS, MP4 in MOV uporabita besedilne sledi mov_text, WebM pa WebVTT. AVI podpira vžig in ločen izvoz podnapisov. Za ločene podnapise so na voljo SRT, ASS, SSA, SUP, VTT, SUB (SubViewer), TTML, SBV, TXT, STL, SAMI in SCC. Za natančno pisavo na telefonu lahko uvoziš licencirano datoteko TTF ali OTF. Pisave, ki niso nameščene ali uvožene, imajo pri prikazu nadomestno pisavo.

Izberi lokalno mapo, oblačno mapo ali obe. Možnost ZIP združi izbrane rezultate v en arhiv na vsakem izbranem cilju. Za Google Drive, OneDrive, pCloud, Dropbox, MEGA in Box izberi račun v sistemskem izbirniku. Če aplikacija ponudnika ne ponuja zapisljive mape, račun priklopi v RSAF. Za prijavo in prenos na oddaljeni strežnik skrbi ponudnik. Aplikacija meri bajte, ki jih preda ponudniku.

Prenos in pretvorba potekata v osprednji storitvi. Med delom so na voljo napredek posamezne faze, preneseni bajti, hitrost in ocena preostalega časa, ko je dolžina znana. **Premor** shrani napredek. HTTPS se nadaljuje od potrjenega položaja, kadar strežnik podpira obsege in označi različico datoteke. Prekinjeno kodiranje posamezne izhodne datoteke se zažene od začetka. Izberi **Počisti začasne datoteke**, ko prenesene kopije in potrjeni prepisi v tem modulu niso več potrebni. Za filme do 25 GB potrebuješ prostor za preneseni vir, izbrane izhodne datoteke in morebitni začasni zvok.

### Filmi iz naprave in oblaka

Prva zvočna sled se pretočno pretvori v enokanalni PCM na disku. Govor aplikacija pošilja v prepoznavo po odsekih do dveh minut in hrani časovne oznake glede na začetek filma. Za nov prepis in prevod potrebuješ ključ OpenAI API in dobroimetje. Pri prekinitvi se lahko ponovi zahteva, ki še ni bila potrjena. Ko je celoten prepis shranjen, zamenjava ciljnega jezika ponovno uporabi prepis. Za izvor z nedoločeno jezikovno oznako se v imenu datoteke uporabi `und`.

Oblike izvoza so SRT, slikovni SUP (PGS), ASS, SSA, VTT, besedilni SUB (SubViewer), DVD IDX/SUB, TXT, TTML, SBV, SCC, STL in SAMI. SCC uporablja CC1, 29,97 sličice/s in nabor znakov CEA-608. Kadar gostota dialoga, začetek brez časa za pripravo ali znaki presegajo zmožnosti zapisovalnika, izberi SRT, ASS ali SUP. TXT shrani samo besedilo. Podvojena imena v paketu dobijo zaporedno številko.

### Modri gumb in oblak

Pri **Naloži iz oblaka** in **Shrani v oblak** tapni ikono svoje storitve. Ob prvi uporabi v meniju lokacij sistemskega izbirnika odpri želeni račun. Za vsako storitev si aplikacija zapomni zadnjo izbrano lokacijo in jo ob naslednjem odpiranju ali shranjevanju predlaga Androidu. Pri shranjevanju lahko izbereš posamezno datoteko, mapo, novo podmapo ali ZIP. Račun dodaj pri ponudniku shrambe. Če storitev v izbirniku manjka, gumb **Poveži račun z RSAF** odpre nastavitve nameščenega ponudnika RSAF oziroma njegova navodila. V njem dodaj Google Drive, OneDrive, pCloud, Dropbox, Box ali WebDAV in omogoči dostop zunanjim aplikacijam. Pri WebDAV uporabi naslov HTTPS. Pri ponudnikih brez izbire map lahko uporabiš izvoz v eno datoteko ali ZIP. [Navodila za RSAF](https://github.com/chenxiaolong/RSAF#usage)

Aplikacija dobi Androidovo dovoljenje za izbrane dokumente. Prijavo in osveževanje dostopa opravi ponudnik shrambe. Odstotek prenosa temelji na prepisanih bajtih. Nekateri ponudniki po zapiranju datoteke še sinhronizirajo podatke s strežnikom. Njihovo obvestilo prikaže stanje te sinhronizacije. ZIP v oblaku najprej nastane v začasni lokalni datoteki. Končani izvirni rezultati se hranijo do novega izbora, zato neuspel izvoz lahko ponoviš brez novega prevoda. Za sprotno branje neposredno s telefona aplikacija uporabi deskriptor datoteke. Pri oblačnih virih brez možnosti premikanja po datoteki pretoči začasno kopijo na disk. Na telefonu mora biti dovolj prostora za to kopijo, zvok in izhodne datoteke.

## Ohranitev podnapisov

- Številčenje in celotne časovne vrstice ostanejo lokalno in se neposredno prepišejo v rezultat. Številke se ne preračunavajo; ohranijo se tudi vodilne ničle in ponovljene številke.
- Vsaka besedilna vrstica dobi svoj ID. Končni rezultat mora vsebovati natanko en neprazen prevod na vsak ID. Veljavni odgovori se shranijo takoj; manjkajoče ali neveljavne vrstice se do trikrat obdelajo v vedno manjših zahtevah, nazadnje posamično s sosednjim besedilom za kontekst. Potrjene vrstice se ob tem ne pošiljajo ponovno. Podvojeni ali neznani ID-ji zavrnejo celoten dvoumen odgovor.
- ID-ji so obvezni ključi v strogi shemi odgovora, s katero API omeji generiranje; niso več poljubno besedilo v polju `id`. Dodatni ključi niso dovoljeni. Branje odgovora preverja podvojene ključe še pred sestavljanjem JSON-objekta, da jih Android ne bi tiho prepisal.
- Dodatni prelomi znotraj odgovora za isti ID se zamenjajo s presledki, brez izpuščanja besedila. Vrstice različnih izvornih ID-jev se nikoli ne združujejo. Prazen prevod ali manjkajoča oznaka oblikovanja še vedno prepreči izvoz nepopolne datoteke.
- Ohranijo se vrstice posameznih govorcev, začetne govorne črtice, oznake HTML, oznake ASS in `\N`. Časovne oznake in številčenje se preverijo še po ponovnem branju končnega SRT.
- Neveljavna izvorna datoteka se zavrne z opisom napake. Aplikacija ne izvozi delno prevedenega SRT. To preverjanje zagotavlja strukturo; pomensko zvestobo strojnega prevoda je treba pregledati.
- Vhod podpira UTF-8 z BOM ali brez, UTF-16 z BOM in starejše angleške datoteke Windows-1252. Izhod je UTF-8, z ohranjenim tipom prelomov LF oziroma CRLF. Največja velikost posameznega SRT je 8 MB.
- Enaka izhodna imena v ZIP-u oziroma enem izvozu dobijo zaporedno pripono. Androidov ponudnik dokumentov pri shranjevanju v mapo ureja trke z že obstoječimi imeni.

## Model in cena prevoda

Izbrani model velja za besedilno prevajanje v vseh modulih. Na voljo so GPT-6.3 Astra, GPT-6.2 Sol, GPT-6.1 Terra, GPT-6 Luna in modeli iz seznama računa. Pri menjavi računa preveri oznako **Ni na seznamu računa**. Dostop do seznama modelov in dovoljenje za pošiljanje prevodov sta ločeni pravici. Za prepis zvoka in sintezo govora aplikacija uporablja namenska zvočna modela.

Ocena pred začetkom temelji na preostalih vrsticah. Pri videu ali zvoku uporabi povprečno eno vrstico na štiri sekunde, kadar pozna trajanje. Pri neznanem obsegu pokaže primer za 1.000 vrstic. Ko dobi besedilo, izračuna tudi oceno za zadnji dokument oziroma skupino vrstic iz prepisa. Na znesek vplivajo dolžina vrstic, dodatne zahteve in sklepanje modela.

**Zadnji zagon** prikazuje žetone, ki jih je za ta zagon sporočil Responses API, tudi pri ponovitvah. Nastavitve prikažejo skupno porabo na tej napravi. Informativni znesek v USD uporablja standardne cene kratkega konteksta in upošteva prijavljene zadetke ter zapise v predpomnilnik. Pri neznanem ceniku aplikacija prikaže žetone brez izračuna cene. Ob prekinitvi povezave pred prejemom odgovora lahko na napravi manjka podatek o porabi. Prepis in sinteza govora se obračunata posebej. Končni znesek je na računu OpenAI. [Cenik OpenAI](https://developers.openai.com/api/docs/pricing/)

## Ključ in podatki

Aplikacija se poveže neposredno z OpenAI API; lasten strežnik ni potreben. Pri prevajanju pošilja dialoge in njihove interne ID-je, pri filmskih zavihkih pa tudi zvočne odseke. API-ključ je šifriran z AES-GCM in Android Keystore. Ni v APK-ju, dnevnikih, izvornem repozitoriju ali varnostni kopiji aplikacije. Odstraniš ga z **Pozabi ključ**. Varnostno kopiranje aplikacije je izključeno.

Izbrane datoteke SRT se kopirajo v zasebni prostor aplikacije; filmi ostanejo na svojem mestu in aplikacija hrani dovoljenje za njihov dostop. Potrjeni prevodi in napredek ostanejo do novega izbora oziroma odstranitve aplikacije. Nov izbor zamenja staro čakalno vrsto po potrditvi. Izvožene datoteke ostanejo v izbrani mapi. Izvorni SRT-ji se ne spreminjajo. Android lahko dolgo delo prekine; aplikacija ga nadaljuje na zahtevo. Pri Androidu 15 in novejšem velja sistemska časovna omejitev storitve `dataSync`.

## Gradnja in preizkusi

Zahteve: JDK 21, Android SDK 35, internet za prvi prenos odvisnosti. Projekt vključuje Gradle Wrapper 8.9 in Android Gradle Plugin 8.7.3.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Za Windows uporabi `gradlew.bat`. Android Studio lahko odpre korensko mapo projekta in prenese SDK. Lokalni debug APK nastane v `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions izvaja enake preizkuse in shrani debug APK kot artefakt **SRT-Prevajalnik-GPT-debug**.

Za podpisano izdajo nastavi `SRT_KEYSTORE`, `SRT_KEYSTORE_PASSWORD` in uporabi ključ z aliasom `srt-release`, nato:

```sh
./gradlew testDebugUnitTest lintDebug assembleRelease
```

Izdaja nastane v `app/build/outputs/apk/release/app-release.apk`. Brez nastavitve podpisnega ključa Gradle izdela nepodpisano izdajo. Podpisni ključ hrani ločeno: za nadgradnjo iste namestitve bo potreben isti ključ. Ključev ne dodajaj v repozitorij.

Preizkusi vključujejo obdelavo in izvoz 30 SRT, filmska postopka z nadomestnimi odgovori API-ja, Androidov vmesnik na Robolectric/Android 15 ter dekodiranje kratkega preskusnega filma na Android emulatorju. To ne nadomesti preverjanja dejanskega prevoda z uporabnikovim API-ključem in fizičnega preizkusa na Samsungu. Podrobnosti so v [TESTING.md](TESTING.md).

### Zapečenje in odstranjevanje podnapisov (1.15.1)

**Serije do 30 epizod**. V enem od obeh razdelkov izberi gumb za serijo in **Dodaj serijo**. Izberi do 30 videov, vsak do 25 GB. Za zapečenje dodaj še po eno datoteko podnapisov za vsako epizodo. Aplikacija jih poveže po imenih in številkah epizod. Pred začetkom preveri pare in jih po potrebi popravi z gumbom **Poveži z videom**. Izberi ciljno mapo in zaženi obdelavo. Aplikacija shranjuje vsako epizodo posebej. Po prekinitvi tapni **Nadaljuj**. Že zaključene epizode se preskočijo.

Pri odstranjevanju v samodejnem načinu aplikacija za vsako epizodo najprej preveri ločene sledi. Če jih najde, jih odstrani brez ponovnega kodiranja. Če jih ni, uporabi obnovo slike z AI. Pri kombinaciji obeh vrst napisov izberi odstranitev zapečenih podnapisov. V seriji je območje samodejno. Za ročno izbiro območja in primerjavo pred in po obdelavi uporabi posamezen video.

**Zapeči podnapise v video** odpre ločen delovni prostor za en film do 25 GB in eno datoteko podnapisov. Po uvozu lahko uporabiš **Samodejno sinhroniziraj** za lokalno analizo govora. V **Predogled in urejanje** preveri čase, popravi besedilo in izberi slog. **Zapri** shrani spremembe. Aplikacija pretvori vhodne podnapise v urejevalno besedilo. Slikovne SUP prebere z OCR. Pri ASS in SSA se lahko izvirni učinki in razporeditev izgubijo. Predvajanje v urejevalniku je odvisno od kodekov telefona.

Izberi MP4 ali MKV in kakovost H.264. CRF 17 daje višjo kakovost in praviloma večjo datoteko kot CRF 20 ali 25. V MKV se zvok kopira, v MP4 se zvok razen AAC pretvori v AAC. **Zapeči podnapise** ustvari nov video. Ponovni zagon prekinjenega kodiranja začne pri prvi sličici.

**Odpeči podnapise iz videa** prikaže število ločenih sledi. Če jih najde, predlaga **Odstrani ločene sledi brez izgube kakovosti** in MKV. FFmpeg kopira slikovne in zvočne tokove brez ponovnega kodiranja. Če vsebnik kodeka ne sprejme, izberi drugo obliko. Ločeni podnapisi se odstranijo vsi hkrati. Napisi, vrisani v sliko, pri tem ostanejo. Hiter pregled do petih sličic z OCR lahko spregleda podnapise ali zazna besedilo v prizoru. Za zapečene podnapise uporabi obnovo slike in preveri rezultat.

V obeh razdelkih **Odpri iz oblaka** in **Shrani v oblak** uporabita Androidov izbirnik datotek. Račun Google Drive, OneDrive ali pCloud mora biti povezan prek ponudnika dokumentov s podporo za izbrano opravilo. Če ponudnik ne podpira pisanja v mape, uporabi RSAF. Napredek shranjevanja meri prenos ponudniku na napravi. Ta lahko sinhronizacijo s strežnikom dokonča pozneje. Za neiskalne vire in za izhodni video je potreben prostor na telefonu.

### Pridobivanje podnapisov

Izberi film. **Samodejno** poišče ločeno podnapisno sled in pri izbiri upošteva izvorni jezik. Posamezno sled lahko izbereš po številki, jeziku in kodeku. Za besedilo, ki je del slike, izberi **Vrisani podnapisi (OCR)**. Območje lahko omejiš na spodnjo ali zgornjo polovico, če so v sliki tudi napisi ali logotipi.

Telefon z lokalnim Tesseractom prebere podnapise brez računa OpenAI. Preveri štiri slike na sekundo in vsakih 30 sekund filma shrani napredek. Pri izbiri **Prevedi pridobljene podnapise** se ponudniku OpenAI pošlje pridobljeno besedilo. Podnapise lahko pregledaš, popraviš in izvoziš v SRT, ASS ali TXT. Ločeno sled (tudi slikovno) lahko brez prepoznave kopiraš v MKS. Vklopljen OCR slikovno sled prebere na ločenem ozadju. Časovne oznake besedilnih sledi se ohranijo, pri OCR pa so približne. Zelo kratki, zabrisani ali stilizirani napisi lahko zahtevajo popravek.

### Pridobivanje in odstranjevanje zapečenih podnapisov

V razdelku **Odpeči podnapise iz videa** izberi pridobivanje podnapisov, odstranitev iz slike ali oboje. Pri združeni obdelavi aplikacija najprej shrani SRT v izbrano mapo, nato vanjo izvozi nov MP4 ali MKV. Za primerjavo odpri **Predogled videoposnetka** in predvajaj isti odsek izvirnika in očiščenega filma. Za majhne ali nenavadno postavljene napise lahko območje označiš na sličici ali vneseš njegove meje v odstotkih. Ročna maska deluje na celotnem trajanju videa.

Za zaznavo aplikacija uporabi lokalni OCR štirikrat na sekundo. Za rekonstrukcijo uporabi [MI-GAN za LiteRT](https://huggingface.co/litert-community/MI-GAN-512-Places2-LiteRT/tree/179a35d8e8a518f6253f9c42fc9b412c6438cf7c) ter prenos obnovljenih delov med sosednjimi sličicami. Model je priložen aplikaciji. Odstranjevanje deluje brez strežnika, prijave in plačila na minuto. Izbirni prevod besedila uporablja uporabnikov OpenAI API. Model oceni zakrito ozadje. Pri premikih, velikih maskah ali bliskih so možni vidni artefakti. Zelo kratki napisi lahko padejo med dva vzorca OCR.

Za obdelavo celovečernega filma je potreben prostor za delno obnovljene sličice, novo kodirano datoteko in njeno kopijo v izbrani mapi. Potreben čas je odvisen od ločljivosti, gibanja in hitrosti telefona. Aplikacija ohrani potrjene 30-sekundne bloke in omogoča preklic. Pri združljivem vsebniku kopira zvočne sledi, pri zvoku, ki ga MP4 ne more vsebovati, uporabi AAC. Za ohranitev takšne zvočne sledi izberi MKV. Nov video se kodira v H.264.

Model MI-GAN je distribuiran pod licenco MIT (app/src/main/assets/licenses/migan.txt). SHA-256 datoteke migan.tflite je ef53f8dca69e5ce29629441128322c4d9a0a527b2a043703e0ab497f2463c25f.

## AI-sinhronizacija in urejanje podnapisov

Različica 1.14.3 poveže več podnapisov z isto epizodo. Prepozna tudi zapisa 1x02 in Season 1 Episode 2. Ko za podnapise manjka video, tapni ime podnapisov v opozorilu in izberi video s seznama ali **Dodaj film**. Nato znova tapni **Sinhroniziraj izbrane** ali **Sinhroniziraj vse**. Pri obdelavi več datotek lahko izbereš **Sinhroniziraj samo povezane**. Nepovezane datoteke ostanejo na seznamu.

Različica 1.14.2 pri AI-sinhronizaciji popravi do sekundo prepozen konec govora tako, da ga omeji na dejansko dolžino posnetka. Če časov ni mogoče uporabiti, telefon lokalno analizira isti del zvoka, označi pripadajoče podnapise za pregled in nadaljuje. Napake povezave, ključa ali dobroimetja še vedno ustavijo postopek. Izvirno besedilo se ohrani.

Če se je postopek ustavil v različici 1.14.0 ali 1.14.1, namesti posodobitev in v turkiznem modulu izberi **Nadaljuj**. Aplikacija ponovno pripravi zvok ter uporabi že potrjene prepise istega posnetka. Nepotrjeni del se znova pošlje v OpenAI. Za nove dele se shranjujejo samo časi in podatek o lokalni analizi.


1. Na turkiznem gumbu izberi film, serijo ali njeno mapo s podmapami. Dodaj do 30 videov (vsak do 25 GB) in do 30 datotek s podnapisi. Pri VobSub izberi IDX in SUB skupaj. Za besedilni MicroDVD brez navedene hitrosti aplikacija uporabi 25 FPS. SUP in VobSub se prebereta z lokalnim OCR. Preveri znake in prelome.
2. Na seznamu preveri povezave po imenu ali oznakah, kot sta S02E03 in 2x03. Z gumbom **Poveži z videom** popravi povezavo. Za urejanje, ročni zamik in referenčno usklajevanje video ni potreben.
3. Način **Hitra** uporablja FFmpeg in lokalno analizo aktivnosti zvoka v 20-ms oknih. **Napredna** po potrditvi pošlje samo odseke prve zvočne sledi v plačljivi OpenAI Whisper. Aplikacija ponovno uporabi že potrjene prepise istega zvoka. Oba načina primerjata časovne vzorce, zato se jezik besedila in govora lahko razlikujeta. Ne prevajata besedila. Pri referenčni datoteki z enakim številom vrstic se prenesejo časi po vrsti, sicer se primerja aktivnost obeh datotek.
4. Iskanje preveri do dve minuti zamika ter razmerja 23,976 / 24 / 25 / 29,97 / 30 FPS in postopno odstopanje do ±5 %. Za večji zamik najprej uporabi ročni popravek v ms. Ocenjeni faktor hitrosti ni meritev FPS iz datoteke SRT. Različni rezi, glasba in prekrivanje govora zmanjšajo zanesljivost. Oranžne oznake in gumb **⚠ Naslednji za pregled** pomagajo preveriti rezultat.
5. V urejevalniku spreminjaj besedilo in čase ter potrdi popravek. Oblikovanje shrani za izbrano epizodo ali za vse. Velikosti in razmiki so v enotah platna ASS 512 × 288, barve v zapisu #RRGGBB, položaj pa v odstotkih. Za manjkajoče pisave se uporabi nadomestna, uvoziš lahko svoje TTF/OTF. Predvajalnik podpira kodeke naprave. Videz je približek izrisa libass.
6. Izberi mapo ali oblačno lokacijo. Ponudnik mora prek sistemskega izbirnika omogočiti dostop do mape. Za Google Drive, OneDrive, pCloud, Dropbox ali skupno mapo računalnika uporabi združljivo aplikacijo oziroma povezavo prek RSAF. Za celotni slog izberi ASS ali trajni vžig. Pri vžigu FFmpeg na novo kodira sliko H.264 (CRF 17), kopira AAC, ostali zvok pretvori v AAC. Izvirniki ostanejo ločeni.

Obdelava je zaporedna. Za zvok računaj približno 115 MB začasnega prostora na uro, za neiskalne vire še kopijo vhodnega videa, za vžig pa prostor za nov MP4. **Premor** shrani mesto v vrsti. **Nadaljuj** začne nedokončano epizodo znova in pri Whisperju uporabi shranjene odseke. Nedokončana zahteva API se lahko ponovi. ZIP se ob prekinitvi sestavi znova. **Prekliči** opusti preostanek vrste in ohrani potrjene rezultate. Izbris s seznama odstrani tudi lokalne kopije in pripadajoče popravke.
