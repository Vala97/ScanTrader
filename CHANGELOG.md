# Changelog

Tutte le modifiche rilevanti a ScanTrader sono documentate in questo file.
Il formato segue [Keep a Changelog](https://keepachangelog.com/it-IT/1.1.0/).

## [Non rilasciato]

## [0.9] - 2026-12-26

### Corretto
- Scatto manuale e auto-scan: una carta salvata dallo scatto manuale (anche se scelta con la ricerca manuale dopo uno scatto non riuscito) ora conta come ultima carta presa. Se la conferma manuale viene chiusa senza salvare (carta scartata), non conta: resta come ultima presa la carta di prima, e la carta scartata non attiva nemmeno il blocco «stessa carta ancora inquadrata». Con l'auto-scan acceso, se subito dopo è inquadrata la stessa identica carta, l'auto-scan non la riprende più; prima la salvava di nuovo appena chiusa la conferma manuale. Lo scatto manuale non viene mai bloccato: premendo il pulsante si può prendere la stessa carta più volte di fila. Vale «due volte di seguito»: dopo una carta diversa, la stessa può tornare. Un'altra lingua o un'altra versione conta come carta nuova; foil e non foil della stessa stampa contano come la stessa carta. Anche accendere o spegnere l'auto-scan non cancella più la memoria dell'ultima carta presa. Il blocco continua ad applicarsi solo all'auto-scan.
- Il log `ScanTrader` scrive `manual: noted last printing set=… cn=… lang=… finish=…` quando una carta presa a mano diventa l'ultima presa, e la riga `autosave: skipped (same printing as last accepted …)` indica chi aveva preso l'ultima carta (`last=manual|auto`).
- Scansione automatica: la stessa carta non viene più cercata più volte insieme. Se un fotogramma chiede una carta che il catalogo sta già cercando, aspetta quella ricerca e ne usa il risultato, invece di mettere in coda le stesse richieste a Scryfall (prima, con la rete lenta, se ne accavallavano quattro e scadevano tutte). Finita la ricerca, la richiesta successiva riparte normalmente.
- Il tempo massimo della ricerca nel catalogo (4 secondi, 7 per il secondo tentativo) ora parte quando la richiesta a Scryfall parte davvero, non mentre aspetta in coda dietro un'altra richiesta. Una richiesta già partita che non risponde scade come prima; l'attesa in coda ha comunque un tetto di 15 secondi.
- Il log `ScanTrader` (anche nelle build release) riporta, nella riga `catalog: no result …` e nella riga `decision …`, quanto è durata la ricerca (`ms=` / `catalogMs=`) e se ce n'era già una in corso (`inflight=none|other|same`).

## [0.8] - 2026-12-07

### Aggiunto
- Collezioni degli amici: la Home ha le schede «Personale» e «Amici». Da «Amici» → «Condividi» scegli quali collezioni mandare (mai la collezione Cardtrader né quelle degli amici); il file JSON parte dal menu di condivisione di Android. Con «Importa», o aprendo il file ricevuto, un'anteprima mostra chi l'ha condiviso, la data e quante copie contiene. Una nuova collezione dello stesso amico sostituisce quella vecchia; eliminare un amico chiede conferma.
- Le collezioni degli amici sono in sola lettura: niente modifica, spostamento, scansione, CSV, tracker o aggiornamento prezzi. I prezzi restano quelli del giorno della condivisione e non entrano nei tuoi totali; il prezzo manuale non viene mai condiviso.
- «Mi interessa» sulle carte degli amici: resta sul telefono, non va nel file e sopravvive quando l'amico ti manda una collezione aggiornata.
- «Cerca in tutte le collezioni» (Personale): una carta per nome, espansione o numero in tutte le tue collezioni, con collezione, quantità e condizione; toccando un risultato si apre la carta.
- «Chi ha questa carta?» (Amici): la stessa ricerca tra le collezioni degli amici, con il nome di chi ce l'ha, e il filtro «Solo «Mi interessa»».
- Impostazioni → «Condivisione con gli amici»: il nome che vedono gli amici.
- Impostazioni › Prezzi › «Fonte prezzo» per gioco: Magic può usare Automatico, CardTrader o Scryfall (Cardmarket); Pokémon usa Cardmarket (TCGdex); One Piece, Riftbound, Yu-Gi-Oh!, Dragon Ball e Union Arena usano CardTrader. Se la fonte scelta non ha un prezzo si usa l'altra, quando c'è.
- Impostazioni › Prezzi › «Prezzo massimo per condizione»: ogni condizione peggiore vale al massimo una percentuale del Near Mint (predefiniti SP 80%, MP 65%, HP 50%, Poor 35%), con «Ripristina predefiniti». Le percentuali non possono crescere scendendo di condizione.
- In conferma, sotto il prezzo Scryfall o Cardmarket, la nota «Uguale per ogni condizione».

### Cambiato
- Backup collezioni: l'esportazione e «Sostituisci» riguardano solo le tue collezioni; quelle degli amici restano. Un file condiviso da un amico non si importa come backup.
- Prezzo CardTrader: mediana dei 5 annunci più economici (non più il singolo minimo). Una condizione peggiore non costa mai più di una migliore e resta entro la sua percentuale del Near Mint. Senza annunci Near Mint, Magic passa a Scryfall.
- «Aggiorna prezzi» in collezione aggiorna anche Yu-Gi-Oh!, Dragon Ball e Union Arena (serve il token CardTrader).
- Il testo del token e il riferimento del prezzo dicono «stima CardTrader» invece di «media»/«minimo».

### Corretto
- Magic: se Scryfall non risponde (rete lenta, connessione assente, troppe richieste) la scansione e «Cerca nel catalogo» mostrano «Scryfall non risponde, riprova» invece di «Carta non trovata» / «Nessun candidato». Prima un errore di rete era indistinguibile da una carta inesistente.
- Magic: dopo il blocco temporaneo di Scryfall (HTTP 429) la scansione manuale e la ricerca per nome aspettano la fine dell'attesa e riprovano da sole (al massimo due volte). La scansione automatica già riprovava al fotogramma successivo.
- Magic: se il set non viene letto e la prima richiesta online supera i 4 secondi, la scansione fa un secondo tentativo con più tempo (7 secondi) prima di rinunciare.
- Il log `ScanTrader` (anche nelle build release) scrive una riga `catalog: no result game=… reason=timeout|busy|network|http|404|empty` quando una ricerca nel catalogo non trova niente.

## [0.7] - 2026-12-01

### Aggiunto
- Magic: in «Cerca / cambia stampa» compaiono tutte le edizioni cartacee della carta, in tutti i set, con la stampa riconosciuta per prima e le altre per anno di uscita (l'anno è nella riga). Se la rete non risponde restano i candidati della scansione. Una stampa scelta dall'elenco esteso si può salvare (#52).
- Barra di scorrimento veloce sul bordo destro della collezione (#50).

### Cambiato
- «Cerca nel catalogo» per Magic cerca in tutti i set: solo il nome mostra tutte le stampe; nome e numero (per esempio `Lightning Bolt 161`) mostrano solo quel numero, o tutte le stampe del nome se non c'è; un nome inesatto passa da Scryfall (fuzzy) e poi da tutte le stampe (#52).
- Senza una carta selezionata, il titolo della schermata di conferma è «Cerca carta» invece di «Conferma carta» (#52).
- Cambiando stampa in fretta, il prezzo di una stampa già lasciata non sostituisce quello della stampa scelta (#52).
- La stringa del pop-up di scelta dell'importazione («Aggiungi» / «Sostituisci») è stata corretta.

### Corretto
- Importazione dei backup JSON: non va più in crash dopo l'importazione e la collezione si importa. I backup esportati dalla 0.7 sono compatibili (nomi canonici e versione nel file); quelli creati con le versioni precedenti alla 0.7 non sono importabili (#51).

## [0.6] - 2026-11-23

### Aggiunto
- Magic: la lingua si riconosce per gioco, dalla sigla accanto al numero di collezione (`0309 R / LCC • IT`) e dalle parole stampate nel tipo e nel testo delle regole (IT/EN/ES, in parte FR/DE/PT, diciture delle carte vecchie comprese). Giapponese e cinese si riconoscono dalla scrittura. Il nome da solo non decide la lingua e non si scaricano più i nomi in tutte le lingue. Senza segnali chiari la conferma mostra «Lingua non riconosciuta · scegli tu» e la carta non si salva da sola (#44).
- Interruttore «Log diagnostici» in Impostazioni, spento di default (#48).

### Cambiato
- Magic: decidono l'immagine, il set e il numero; il nome letto serve solo a sciogliere un pareggio (#44).
- In memoria resta solo la galleria del gioco scelto. All'avvio si carica solo l'ultimo gioco usato, le Impostazioni non caricano gallerie e i cataloghi `.stcat` si leggono a blocchi: la galleria Magic si carica in circa 3 s invece di 14 (#47).
- Nella release restano nel log solo la riga `decision`, gli avvisi e gli errori; il resto torna con «Log diagnostici» (#48).
- Il backup di Android e il trasferimento tra telefoni escludono token e password cifrati, pack e gallerie (`vision/`), cataloghi Riftbound e CardTrader, lo stato del DLS Tracker e il database di WorkManager. Collezione e impostazioni restano nel backup (#48).

### Corretto
- Le carte inquadrate in verticale non vengono più lette capovolte nell'APK firmato: la rotazione arriva dal montaggio del sensore (#44).
- Magic: il titolo non viene mai preso da copyright, artista, anno, numero di collezione o riga set+lingua (#44).
- OCR: le immagini si liberano solo dopo che ML Kit ha finito (#44).
- La scansione manuale non esaurisce più la memoria: raddrizzamento su un'immagine più piccola, foto decodificate a circa 2000 px, ritagli liberati, cache limitate e un messaggio chiaro se la memoria finisce lo stesso (#46).
- Il catalogo Magic (e Pokémon) include solo i set già usciti. La versione e l'ultimo set non usano le anteprime future, e un set già pubblicato si aggiorna se arrivano carte nuove. Una esecuzione manuale può ripubblicare anche senza un set nuovo (#42).
- «Ultimo set» di Magic preferisce il set principale quando più set escono lo stesso giorno (Star Trek invece di Star Trek Tokens) (#43).
- L'aggiornamento giornaliero del catalogo Pokémon non si interrompe più sul formato del conteggio carte di TCGdex (#45).

## [0.5.2] - 2026-11-17

### Corretto
- Lo scan automatico torna al collegamento della fotocamera che funzionava prima della cornice nuova: anteprima, scatto e analisi insieme, con il ritaglio di prima.
- Se nome, set e numero sono già letti, la carta si mostra subito, senza aspettare la galleria. Una galleria lenta si interrompe, e un risultato della carta precedente non viene salvato.

## [0.5.1] - 2026-11-17

### Corretto
- Lo scan automatico riparte: anteprima, scatto e analisi si collegano insieme, e se la cornice non si installa l'analisi parte lo stesso.
- Se Scryfall non risponde in tempo e numero e set sono letti, una seconda richiesta precisa attende più a lungo prima di arrendersi.
- La riga della carta inquadrata non resta sulla carta precedente quando l'analisi si interrompe.

## [0.5] - 2026-11-17

Novità di ScanTrader 0.5
- Etichetta «Foil» nella collezione, accanto alla lingua.
- Nuova schermata di scansione, con l'ultima carta salvata e il pulsante «Apri», che si può nascondere.
- «Apri» modifica solo la copia appena scansionata.
- Selezione multipla nella collezione per eliminare più carte insieme.
- Conferma prima di eliminare una collezione, con il numero di carte e copie.
- I cataloghi delle carte si aggiornano da soli in background, e in Impostazioni vedi la data dell'ultimo aggiornamento e l'ultimo set.
- La cornice di scansione resta centrata quando riapri la fotocamera.
- Riconoscimento migliorato per alcune carte Magic (Mirkwood) e correzioni sulle lingue Magic.
- Testi dell'introduzione rivisti.

## [0.4] - 2026-11-09

### Aggiunto
- Accanto al valore della collezione, «Aggiorna prezzi» rilegge il prezzo di mercato di tutte le carte di quella collezione, non solo di quelle filtrate. Un prezzo scritto a mano resta quello effettivo. Se la richiesta fallisce resta il prezzo precedente.

### Modificato
- Numerazione visibile 0.4, codice interno 5. Le versioni 1.0–1.3 restano nello storico.
- «Aggiorna prezzi» e «Aggiorna prezzo» rileggono anche Pokémon (Cardmarket, senza importo holo) e One Piece (listino CardTrader della stampa salvata, comprese le DON!!). Senza token CardTrader, One Piece non si aggiorna e il prezzo già salvato resta.

### Corretto
- «Nuova collezione» dentro «Sposta» crea la collezione anche se il tracker non ha uno specchio. Lo specchio, quando c’è, non si può usare come origine o destinazione.
- Icona dell’app e schermata Informazioni: il medaglione circolare riempie il quadrato. Fuori dal cerchio è trasparente, in `docs/branding/app_logo.png`. Le maschere del launcher possono tagliare il bordo.
- Dentro una collezione, «Seleziona» sostituisce l’icona rinomina. Il nome della collezione si rinomina tenendolo premuto; dalla lista delle collezioni la rinomina resta com’è. Si possono selezionare le carte visibili con i filtri attivi, anche se poi i filtri cambiano. «Sposta» le porta in un’altra collezione locale, o in una nuova, tutte le copie o solo una parte. Le righe compatibili si uniscono; lingua, condizione, foil e variante restano separate. Annullare non sposta nulla. La collezione Cardtrader del tracker non si sposta e non riceve carte. Non parte nessun invio al tracker.
- Nei filtri della collezione il pulsante si chiama «Rimuovi filtri».
- Tolto il campo Condizione dalle Impostazioni. In conferma e sulla carta resta il selettore, e l’ultima condizione scelta al salvataggio resta quella proposta.

## [1.3] - 2026-11-08

### Aggiunto
- In Impostazioni, backup e ripristino delle collezioni in JSON ScanTrader (Aggiungi o Sostituisci all’import; la collezione mirror Cardtrader del tracker resta fuori).
- In conferma, con «Rileva lingua dalla carta» acceso, sopra l’immagine compare lo stato della lingua: in analisi, riconosciuta o non trovata.
- In auto-scan, appena sopra Impostazioni scan e dentro l’area della fotocamera, un’etichetta mostra l’ultima carta salvata (nome, set, numero, lingua, ora) e lo stato di quella inquadrata: «Già salvata», «Nuova: …» o «Analisi in corso…».
- Al primo avvio l’app misura Milo con NNAPI e con la CPU e tiene il più veloce. Sul Pixel 9 Pro ha vinto la CPU (circa 0,5 s contro 3,3 s a embed; NNAPI spezzava il grafo in 90 partizioni).

### Modificato
- L’attesa auto-save in Impostazioni è un campo numerico in secondi (0 = disattivato). Il countdown parte subito al riconoscimento, senza aspettare la detection della lingua.
- Tolto il dropdown Lingua dalle Impostazioni generali: vale il rilevamento dalla carta o l’ultima lingua usata al salvataggio.
- I banner «Salvataggio automatico» / «Salvataggio automatico annullato» restano solo con le informazioni di debug; il pulsante mostra ancora «Salva tra Ns…».
- Milo riceve la carta raddrizzata sui quattro angoli della guida, a piena risoluzione (CardDewarp), non più il ritaglio quadrato con lo sfondo, e parte insieme all’OCR.
- Il primo frame con nome e numero sicuri va subito al catalogo, senza debounce. La rete del catalogo si ferma dopo 3 secondi e si usano i dati locali.
- La conferma automatica accetta Milo da 0,60 se il numero di collezione coincide, anche senza nome. Se nome e numero coincidono, basta una confidenza da 0,62.
- Se la lettura non è ancora stabile, il frame non aspetta Milo. Con set e numero la stabilità usa quelli; un nome quasi uguale conta come la stessa carta.

### Corretto
- Sulle carte vecchie il numero xx/xxx si legge dopo «Wizards of the Coast», con o senza «Inc.». Gli anni del copyright non diventano il numero.
- Un titolo italiano si riconosce da Scryfall anche se il nome inglese è diverso. Se la fascia del titolo è vuota, un secondo passaggio al 22% con enhance legge il nome. La lettura dell’intera carta è di nuovo quella completa.
- Se la lingua non arriva in tempo, resta quella dell’ultima carta salvata. Lo spagnolo si sceglie solo con un indizio vero.
- Dopo l’attesa della lingua il salvataggio parte comunque. Un tocco sull’anteprima non lo annulla più.
- Cambiando carta, la precedente non resta in conferma (gate softFail).
- Finché la carta già salvata resta inquadrata, l’analisi si mette in pausa.

## [1.2] - 2026-11-01

> **Stato dei giochi nuovi:** Riftbound funziona bene (provato sul telefono, anche in autoscan). One Piece: **l'autoscan non funziona ancora** (con la foto manuale sì); ci sta lavorando Vala. Dragon Ball, Yu-Gi-Oh! e Union Arena: solo test automatici, non ancora provati con carte vere.

### Aggiunto
- Il catalogo Magic non è più il file fisso del 2026-07-09. Si legge dall’indice `stcat-index.json` (id `mtg`), si controlla lo sha256 e in Impostazioni compare la data. Se l’indice ne ha una più nuova, il pulsante diventa «Aggiorna».
- Le chiamate a Scryfall, TCGdex e CardTrader ritentano un HTTP 429 o 503, rispettando `Retry-After` e con un’attesa che raddoppia, per un numero limitato di tentativi. Il log HTTP c’è solo nelle build debug e non scrive l’intestazione `Authorization`. Il modello Milo e il catalogo MTG scaricati da Hugging Face si controllano con lo sha256: se non torna, il file si cancella e compare «File danneggiato (checksum). Il pack non è stato installato.»
- `bundleRelease` produce un AAB con la stessa firma e lo stesso minify dell’APK. Per Play: `bundleRelease -Pscantrader.githubSelfUpdate=false` (niente aggiornamento da GitHub, ABI `arm64-v8a` e `armeabi-v7a`). L’APK di GitHub resta solo `arm64-v8a`. Il workflow, lanciato a mano, carica l’AAB come artifact e non sul release `app-update`.
- Con l’auto-scan acceso il pulsante centrale non si preme: un anello di attesa resta fisso (non segue l’analisi di ogni frame, che prima lo faceva lampeggiare). Lo scatto manuale è un pulsante rotondo con la fotocamera, a destra, sempre visibile («Scatto manuale»). Il tocco non aspetta la fine del frame in corso: quel risultato si scarta, parte la foto, e un anello sul pulsante segnala l’attesa. La conferma resta aperta finché non si salva o si annulla; solo allora l’auto-scan riprende. La foto manuale non si salva da sola, anche se è la stessa carta. Il blocco «non due volte di fila» vale solo per l’auto-scan.
- Nella barra chiusa di Impostazioni scan non c’è più il chip della torcia. La torcia resta il pulsante in alto e l’interruttore nel pannello aperto.
- Sulla schermata di scan, accanto alla torcia, un pulsante della stessa forma accende o spegne l’auto-scan. È evidenziato se è attivo e attenuato se è spento. Un avviso breve dice «Auto-scan attivo» o «Auto-scan disattivato». La scelta è la stessa di Impostazioni scan e resta per la sessione successiva. Se la conferma di una carta è aperta, vale dalla carta dopo.
- **Riftbound.** Catalogo da CardTrader (serve il token), scaricato alla prima carta e tenuto sul telefono. Il codice si legge in basso a sinistra (`OGN • 001/298`, anche `OGN 001/298`); `007a` è l’Alternate Art, un numero oltre il totale del set è la Showcase, `s` la firmata. Salvataggio automatico solo con espansione e numero esatti. Foil per rarità: Comune e Non comune a scelta, le altre sempre foil (interruttore bloccato). Prezzo dalla media CardTrader. Se il catalogo non si legge, lo scan mostra l’errore di CardTrader; in conferma si cerca anche per nome.
- **One Piece, Dragon Ball Super Fusion World, Yu-Gi-Oh!, Union Arena.** Un solo motore (`CtGameCatalog`): il catalogo CardTrader si scarica un’espansione alla volta, quando si legge un suo codice, e resta in `files/catalogo-<gioco>` per 14 giorni. Lettura del codice (`OcrParser.ctCode`): One Piece `OP02-013` / `ST10-014` / `EB01-001` / `P-041` e Dragon Ball `FB02-075` / `FS03-14` in basso a destra, Yu-Gi-Oh! `POTD-EN003` (la lingua del codice diventa la lingua della carta), Union Arena `UE20BT/TSK-2-001` in basso a sinistra (con lo stesso numero decide il nome letto in alto). Si cerca solo nelle espansioni del gioco scelto: `op02` di Yu-Gi-Oh! non risponde a One Piece. Con una sola carta per quel codice si salva da sola (`MatchFusion.evaluateCtCode`); con più versioni (Alternate Art, promo dei tornei, ★) si sceglie dalle immagini. Niente interruttore foil: CardTrader non ha il foil per questi giochi.
- **Collezione divisa per gioco › espansione**, con le sezioni che si chiudono. La scelta del gioco scorre (sette giochi); il selettore sulla schermata di scan scorre in orizzontale.
- **Collegamento al DLS Tracker** (home → icona carrello: indirizzo, utente, password cifrata nel Keystore). Ogni carta salvata parte con un codice unico e resta in una coda in uscita finché il tracker non la conferma: niente carte perse se cade la rete, niente doppioni se si riprova. Solo il tracker scrive su CardTrader, dopo 10 minuti e con le sue Regole prezzi. «Manda al tracker» nella collezione manda le copie non ancora mandate. Le vendite segnate nel registro tolgono le copie dalle collezioni (e le rimettono se la vendita viene annullata). La collezione «Cardtrader» è lo specchio, aggiornato da solo, dei propri annunci; non compare in «Salva in». La schermata del tracker mostra l’inventario per gioco ed espansione e lo stato della coda.
- **Riconoscimento per immagine dei giochi CardTrader** (sperimentale, per ora One Piece: l'autoscan non funziona ancora). Una galleria Milo (`.stcat`, stesso formato dei Pokémon) costruita dalle immagini CardTrader; l'id di ogni carta porta già i dati del blueprint. L'app la scarica quando si sceglie il gioco da `BuildConfig.CT_GALLERY_URL` (`-Pscantrader.ctGalleryUrl=…`): **vuoto = funzione spenta**, come nella build normale. Con la galleria: il codice letto più un'immagine netta scelgono la versione e la carta si salva da sola; senza codice si salva solo con un'immagine molto netta; altrimenti l'autoscan apre la conferma con la carta proposta. Soglie (`MatchFusion.CT_VISUAL_*`) misurate su 500 foto simulate: nessuna carta sbagliata salvata.
- Nuovi test: `RiftboundTest` e `CtGamesTest` (codici stampati con errori OCR, versioni, catalogo sul telefono senza rete, codici di altri giochi).

### Modificato
- Il token CardTrader non entra più nell’APK. Si scrive solo in Impostazioni e resta cifrato sul telefono. Se `local.properties` contiene `cardtrader.token`, o se si passa `-Pscantrader.cardTraderToken`, la build si ferma.
- In Informazioni ci sono i link a Licenza (AGPL-3.0) e Informativa privacy. Accanto al download del pack neurale si ricorda che il modello Milo è AGPL-3.0.
- Nell’introduzione, l’ultima pagina divide l’elenco in Magic e Pokémon. Il pack neurale Magic mostra la dimensione, se è nota, e «da scaricare» o «già installato». Ogni catalogo Pokémon fa lo stesso quando lo stato è noto. Il pulsante è «Scarica tutto», «Scarica pack Magic» o «Scarica cataloghi Pokémon», e non compare se pack e cataloghi sono già sul telefono.

### Corretto
- La versione release non si chiude più all’avvio. R8 toglieva la firma generica dei TypeToken di Gson, usata dalla cache TCGdex. Le regole ProGuard tengono TypeToken e le classi in `vision`.

## [1.1] - 2026-10-28

### Aggiunto
- L’APK di release si firma da `keystore.properties` (ignorato da git) o dalle variabili `SCANTRADER_KEYSTORE_*`. Senza keystore la release si compila comunque, non firmata. Minify e riduzione delle risorse sono attivi; nell’APK di release resta solo `arm64-v8a` (la debug tiene tutte le ABI). `VERSION_NAME` e `VERSION_CODE` stanno solo in `app/version.properties`.
- All’avvio l’app controlla un aggiornamento su GitHub, al massimo una volta al giorno, dall’URL fisso del release prerelease `app-update` (non da `releases/latest`, che resta ai cataloghi). In Impostazioni generali ci sono «Controlla aggiornamenti automaticamente» (acceso) e «Controlla aggiornamenti». Se c’è una versione più nuova, un dialogo offre «Aggiorna» e «Più tardi», con le note. Il file si scarica, si controlla lo sha256 e si installa solo se torna; altrimenti non si installa nulla. Senza il permesso di installare da questa origine, un messaggio indica le impostazioni. Una build Play passa `-Pscantrader.githubSelfUpdate=false` e nasconde il controllo. L’indice si prepara con `tools/publish_app_update` (lo script non carica nulla).
- Nella collezione i filtri e l’ordine stanno in un pannello chiuso di default, accanto alla ricerca. Un puntino segnala un filtro o un ordine diverso dal numero di collezione. Copie, valore e «Azzera» restano sempre visibili. Lo stato aperto o chiuso resta salvato per quella collezione. La ricerca trova anche l’espansione: nome del set già salvato o letto dalla cache locale (inglese e, se c’è, il nome nella lingua stampata) e codice set, per esempio «Morningtide», «Foundations» o «fra». Mentre si scrive non parte nessuna richiesta di rete.
- Nella collezione si cerca per nome stampato o nome inglese, con filtri per espansione, lingua, condizione e foil/normale. L’ordine può essere nome, prezzo crescente o decrescente (vale anche il prezzo scritto a mano), data di aggiunta o numero di collezione. Senza un altro ordine le carte restano raggruppate per espansione. In alto compaiono copie e valore del risultato. I filtri restano salvati per quella collezione finché non si tocca «Azzera».
- In Impostazioni generali, «Riconoscimento Pokémon» elenca i cataloghi da scaricare, con stato («Pronto · N carte» o «Non installato»), versione e dimensione. «Scarica», «Aggiorna» e «Rimuovi» lavorano in background: il file si scarica, si controlla lo sha256 e si installa solo se il catalogo è valido. Se il download o il checksum fallisce, quello già installato resta. «Controlla aggiornamenti» legge l’indice e segnala una versione più nuova. «Importa .stcat» compare solo con «Mostra informazioni aggiuntive (debug)» acceso. L’indice si pubblica con `tools/publish_stcat` (lo script non carica nulla da solo).
- Una collezione si rinomina dalla home (pressione lunga o matita) e dalla sua schermata. Le carte restano collegate: cambia solo il nome. Un nome vuoto o già usato da un’altra collezione non viene salvato.
- In Impostazioni scan, «Soglia auto-salvataggio» va dal 50% al 99% (predefinito 74%). Sotto la soglia la carta resta in conferma. Restano le regole di prima: il nome viene solo dal titolo, un set e un numero senza nome non si salvano da soli, la stessa stampa non passa due volte di fila e i codici set sconosciuti si scartano.
- In Impostazioni generali, «Mostra informazioni aggiuntive (debug)» è spento. Il banner «Conferma a mano» e la percentuale di match compaiono solo se è acceso. Il salvataggio automatico resta visibile.
- Nella scheda carta si può scrivere un prezzo. Quel prezzo sostituisce quello automatico, anche nel CSV CardTrader, finché non si tocca «Ripristina prezzo automatico». Il Pokémon non ha un prezzo foil.
- Al primo avvio un'introduzione a pagine (si scorre, con i pallini). «Salta» è sempre visibile; «Avanti» sull'ultima pagina diventa «Inizia». Le pagine spiegano lo scan di Magic e Pokémon, come inquadrare titolo e numero di collezione, l'auto-scan (soglia e niente doppione di fila) e l'export CSV per CardTrader. L'ultima pagina chiede il permesso della fotocamera e propone il pack neurale Magic e i cataloghi Pokémon, al posto del dialogo precedente. Se il permesso è negato si può continuare. Compare una sola volta: chi aveva già risposto a quel dialogo non la rivede. In Impostazioni, «Rivedi introduzione» la riapre.

### Modificato
- Dalle impostazioni di scan è sparita l’opzione «Sessione». Lo scan resta quello di una carta alla volta.
- Icona dell’app: medaglione blu e oro (cristallo, teschio, due uccelli e i simboli elementali) al posto del robot. Icone legacy e adattiva, con il disegno nel 66% centrale così la maschera non taglia il medaglione, fondo `#233154` (bordi dell’immagine) e strato monocromatico. In **Informazioni** si vede la nuova icona. L’originale è in `docs/branding/app_logo.jpg`.
- README allineato allo stato attuale: pack neurali, auto-scan con conferma, nomi in altre lingue, lettura del codice set, niente prezzo foil per Pokémon, CSV con nome inglese e `scryfall_id` inglese (va riesportato dopo l’aggiornamento), AGP 8.13.2 / Gradle 8.13 / JDK 17, nuova icona.

### Corretto
- La lingua è quella stampata sulla carta. «Druido del Suolo Avvizzito» (Morningtide 59) resta italiano anche se Scryfall ha solo la stampa inglese: il prezzo e l’export CardTrader usano ancora il nome inglese, e in collezione la lingua è `it`. Un’altra lingua della stessa stampa non viene bloccata come duplicato. Nel log: `lang: Italiano evidence=title=it not-en cue=…`.
- Il nome della carta è solo il titolo in alto. «Resistenza di Tam» e «Winter, Giocatore di Squadra» restano il nome anche se contengono una parola che compare anche nelle regole (`giocatore`, `creatura`, `terra`, `bersaglio`, `carta`, `magia`, `resistenza`, `danno`). Una riga che è davvero una frase di regole o una riga di tipo (`Stregoneria`, `Creatura — Guerriero`) non diventa il titolo. Se la fascia del titolo è vuota o illeggibile, il nome resta vuoto. Un titolo tagliato (`Winter, Giocatore di Squadr`) conferma comunque la carta col nome stampato intero. Vale anche per le facce adventure, le split, le bifronte e i Pokémon, il cui nome è comunque in alto.
- Un hit per set e numero di collezione, in locale o online, non si salva da solo se il titolo letto non conferma la carta. `fra` 13 letto al posto di 130, senza nome, non accetta più Kindred Judgment (confidenza 0,98). Si continua a inquadrare finché il nome non torna.
- In auto-scan due letture della stessa carta contano come stabili anche se l’OCR scambia `I`, `l`, `1` e `|`, `O` e `0`, o la forma dell’apostrofo (`Silenziare I'Eco` e `Silenziare l'Eco`, fra 66). Il nome mandato al catalogo resta quello letto.
- L’app si apre di nuovo su una collezione già salvata (database versione 4). L’aggiornamento alla versione 5 resta una migrazione esplicita: se manca o fallisce, il file non viene cancellato.
- In collezione le copie uguali stanno su una sola riga e la quantità si somma. Contano collezione, gioco e id della stampa inglese (`catalogScryfallId`, altrimenti `scryfallId`; per Pokémon `tcgdexId`). Senza id contano set (maiuscole/minuscole indifferenti) e numero di collezione, senza zeri iniziali e con il suffisso lettera. In più lingua, condizione, foil e variante (etched, showcase, frame, promo, senza il bit foil). Il nome stampato non conta. Foil e non-foil, un’altra lingua, un’altra condizione o un’altra variante restano righe diverse; il foil Pokémon resta spento. All’aggiornamento le righe già doppie si uniscono: si sommano le quantità e si tengono nome, immagine e prezzo più recenti. Se l’aggiornamento non riesce, il database non viene cancellato. In home «N carte» conta le copie.
- Dopo il primo match di un set, lo scan scarica in background l’elenco di quel set (nomi nelle lingue del catalogo, numero, id) e lo tiene in cache per 14 giorni. Le carte successive dello stesso set si risolvono in locale (`catalog local hit set=fra ms=…`), di solito sotto i 100 ms, con le stesse regole di prima. Se la carta non c’è in cache si usa ancora Scryfall o TCGdex. Vale anche per i set Pokémon già noti al catalogo. Il download non blocca lo scan. Il prezzo Cardmarket di un Pokémon letto solo dall’elenco del set può mancare: l’elenco non include i prezzi.
- In auto-scan la stessa stampa non viene accettata né salvata due volte di fila. Contano gioco, set, numero di collezione, lingua e variante (finish, frame, promo). Un’altra lingua o un’altra versione della stessa carta passa. Mentre il catalogo cerca la carta successiva, la conferma non tiene in vista il risultato precedente.
- Un codice set letto dall’OCR che non esiste nel catalogo (`div` da «diventare», accanto a «Momento chiave») viene scartato prima della ricerca. Non entra nella query Scryfall e non allunga lo scan. I set veri che non sono una stampa di quel nome restano scartati dopo, come prima (`set discarded (not a printing of …)`).
- L’export CSV CardTrader scrive il nome inglese del blueprint (`Frogtosser Banneret`, `Smitten Swordmaster // Curry Favor`) e, se la stampa salvata non è inglese, lo `scryfall_id` di quella stampa. Il titolo in collezione resta quello stampato. `it` resta la lingua della copia. Le righe già salvate si risolvono al momento della condivisione, anche senza rete se il nome catalogo c’è già. Senza rete e senza nome catalogo si esporta il titolo salvato.

## [1.0] - 2026-10-24

Prima versione: scan Magic e Pokémon, collezioni locali, conferma con salvataggio automatico solo sui match forti, prezzi in euro e export CSV per CardTrader.

### Aggiunto
- Durante la schermata di scan lo schermo resta acceso (`FLAG_KEEP_SCREEN_ON`), così il telefono non va in blocco da solo. Il flag si toglie uscendo dallo scan.
- Scelta della **lente** nel pannello Impostazioni scan (e in Impostazioni): Automatica, Principale, Ultra-grandangolo, Teleobiettivo. Si elencano le fotocamere posteriori, comprese le lenti fisiche della multi-camera logica (nome in base alla focale). Se una lente fisica non si può aprire, si usano gli zoom 0,5× / 1× / 2× / 5× dentro l’intervallo dello zoom. Con una sola scelta il selettore resta nascosto. La preferenza è salvata; torcia e auto-scan restano attivi.
- Schermata **Informazioni**: versione visibile letta da `BuildConfig` (`Versione V1.0 (build 1)`). Le build debug aggiungono il suffisso `· debug`.
- Riconoscimento neurale **Pokémon**: import di un pack `.stcat` (gallery Milo su catalogo TCGdex EN) da **Impostazioni → Riconoscimento Pokémon → Importa .stcat**.
- Strumento `tools/build_pokemon_stcat` (Python) per generare `pokemon.stcat`, con modalità smoke su pochi set.
- Selezione della fotocamera posteriore da usare per la scansione (`CameraDevices`).
- Conversione dei frame CameraX in bitmap dritte con gestione rotazione/EXIF (`CameraBitmaps`), così il ritaglio colpisce titolo e numero di collezione.
- Auto-Scan con salvataggio automatico in collezione dopo un'attesa configurabile.
- In **Impostazioni generali**, «Rileva lingua dalla carta» (attivo di default). In conferma la lingua è quella del titolo letto, confrontato con il nome stampato (Scryfall `it`/`de`/`fr`/`es`/`pt`/`ja`/… o il nome TCGdex). Se il confronto non è chiaro, resta l’ultima lingua scelta. Con l’interruttore spento si usa solo l’ultima lingua.
- Prezzo medio Magic da Scryfall in euro (`prices.eur` / `prices.eur_foil`), senza token. CardTrader è opzionale: solo se in Impostazioni c’è un token API (cifrato nel Keystore del telefono, non nel progetto) si cerca l’espansione, il blueprint con lo stesso `scryfall_id` e la media delle inserzioni (lingua, condizione e foil se ce ne sono, altrimenti tutte). Senza token non parte nessuna richiesta a CardTrader. L’etichetta dice la fonte (`Scryfall`, `Scryfall (circa)`, `CardTrader`, `Cardmarket`).
- Nuovi test: `CameraBitmapsTest`, `EmbeddingCatalogStcatTest`, `GalleryMergeTest` e casi aggiuntivi per OCR, fusione dei match e catalogo Pokémon.

### Modificato
- Export CSV CardTrader allineato a `POST /product_imports`: lingue con i codici (`en`, `it`, `fr`, `de`, `es`, `pt`, `jp`, `kr`, `zh-CN`), Damaged esportato come `Poor`, colonna `price_cents` in centesimi. Un file per gioco; su CardTrader va scelto aggiungi allo stock.
- Icona dell’app: medaglione con il robot e la sfera ciano, al posto dell’icona blu. È usata come icona adattiva (anche monocromatica) e compare in piccolo in **Informazioni**.
- Interfaccia ridisegnata in stile Material 3 con palette blu, in chiaro e in scuro: sfondi blu navy, primario blu acceso, accenti ciano. Tipografia, angoli, spaziatura, card e controlli sono allineati su tutte le schermate (home, scan e pannello impostazioni, conferma, collezione, informazioni, dialoghi e banner).
- Scelta del gioco prima dello scan: card grandi con i loghi Pokémon e Magic. Gli stessi loghi, in piccolo, compaiono nel selettore del gioco sulla schermata di scan.
- Versione dell’app impostata a `versionName` `1.0` (`versionCode` 1). Il salvataggio automatico in conferma parte solo se il match supera la soglia forte (74%); i match deboli restano da confermare a mano.

### Corretto
- Il prezzo Magic non resta più su «n/d» quando la stampa letta (spesso non inglese) non ha `prices.eur`. Si mostra l’euro della stampa esatta; se manca, quello della stampa inglese con lo stesso set e numero di collezione; se manca ancora, il più basso tra le ristampe con un prezzo in euro e, a parità, la più recente. Quei due fallback sono segnati `Scryfall (circa)`. Il prezzo in dollari non viene mostrato.
- L’auto-scan di una carta italiana non resta più ~20 secondi su «analisi in corso» quando l’OCR legge `l'Ostinazione Mortale` o `'Ostinazione Mortale` e la gallery trova il nome inglese (Mortal Obstinacy). L’apostrofo e l’articolo `l'` / `L'` / `1'` in testa al titolo si tolgono. Il nome stampato nella lingua di scan (Scryfall, in cache) si confronta subito con l’OCR; se resta un conflitto di nome, la ricerca nel catalogo parte al primo frame, senza aspettare la stabilità. Il download dell’immagine non blocca il salvataggio: parte in background e la conferma la mostra appena è pronta. Numero uguale e hit visivo (collector 17, visual ≥ 0,55) bastano per accettare.
- L’auto-scan non resta più fermo su «analisi in corso» quando legge sempre lo stesso nome e numero. La ricerca parte dopo due letture uguali (nome + numero + set) e, se l’id non cambia, si ripete dopo circa 2 secondi: non resta bloccata per sempre. Con nome e numero già stabili non rifà l’OCR dell’intera carta. Se il pack Magic è installato, il riconoscimento visivo può salvare la carta anche mentre la ricerca nel catalogo è in attesa (es. «Bolla Protettiva» / Protective Bubble, numero 80).
- «Stendardiere del Lancio della Rana» è Frogtosser Banneret. Il 64/150 è Morningtide (`mor`, 150 carte), non Bloomburrow. Se il nome inglese non torna nulla, la ricerca `lang:it !"…"` usa il nome stampato italiano e, con il numero di collezione, sceglie quella stampa.
- Il nome della carta non include più il costo di mana in alto a destra (`Llanowar Elves G`, `Shivan Dragon 4RR`, `Counterspell UU`, `Pioppo Tagliaerbacce 2G`, simboli `{G}`). Il ritaglio del titolo lascia fuori il lato destro della barra. Se la ricerca per nome fallisce, si riprova senza quei token; se ci sono set e numero, quelli restano la prima query. Su Pokémon si ignora anche `PS 120` / `HP 120`.
- Scan Magic che non trovava la carta (es. «Pioppo Tagliaerbacce», 83/150) con Scryfall in 429. Le chiamate sono in coda, distanziate (~10 al secondo), con cache anche dei «non trovato» e pausa dopo un HTTP 429 (`Retry-After`). In auto-scan, durante la pausa, compare «Scryfall occupato, riprovo…» e non partono nuove query. Lo stesso testo OCR non viene chiesto di nuovo a ogni frame.
- Il numero e il set si leggono su tutta la fascia bassa della carta (sinistra, centro e destra, circa il 15% in basso), non solo in basso a sinistra. Un intervallo di copyright (`1993-2008`, anche `01993-20O8`) e la riga Wizards non diventano più set o numero. `N3/150` torna `83/150`. Se il titolo in alto è quasi uguale a una frase del testo completo, si usa quella.
- Se il pack Magic non è installato, lo scan lo segnala: il riconoscimento resta sull’OCR.
- Dopo il salvataggio, tornando allo scan, lente e zoom restano quelli di prima (anche il pinch e il preset della lente). Il rapporto 1× che la fotocamera riporta al bind non sostituisce l’inquadratura.
- Aprendo **Impostazioni scan** l’anteprima non si blocca più e il riquadro della carta resta della stessa misura. Il pannello è un overlay: non ridimensiona la preview e non rifà il bind della fotocamera.
- Dopo il salvataggio, automatico o manuale, si torna subito allo scan dello stesso gioco, con la fotocamera pronta e l’auto-scan riarmato. Non si ripresenta la scelta Pokémon / Magic.
- Parser OCR molto più robusto (nomi, set, numeri di collezione) e lookup del catalogo migliorato per MTG e Pokémon.
- Fusione dei risultati (OCR + fingerprint + gallery neurale) e gestione dei pack neurali rivisti.
- Schermate di scansione, conferma e impostazioni riorganizzate (impostazioni generali scorrevoli: lingua, condizione, attesa auto-scan, fotocamera).
- README aggiornato con le istruzioni per il pack Pokémon.
- Dipendenza `androidx.exifinterface` 1.3.7.

### Note
- Cache immagini e file `.stcat` generati sono esclusi da Git (`.gitignore`).

## 2026-10-19

### Aggiunto
- Matching visivo ibrido: re-ranking con fingerprint e gallery on-device per MTG, pack neurale Milo opzionale, fix ONNX per pagine da 16 KB e diagnostica logcat per le scansioni fallite.
- MVP Android iniziale: scansione carte MTG/Pokémon, collezioni, export CSV per CardTrader.