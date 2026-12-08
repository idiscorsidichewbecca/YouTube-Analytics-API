# Channel Growth Manager

Estensione MCP di Chewbecca Studio, abilitata quando `app.mcp.enabled=true` e `app.performance.enabled=true`. Riutilizza Google OAuth, i client Data/Analytics, il catalogo proprietario e le bozze editoriali esistenti. Non richiede chiavi nuove né migrazioni DB.

## Workflow operativi

| Modulo | Tool MCP | Operatività |
|---|---|---|
| SEO | growth_seo | Ricerche reali del canale, sorgenti e video suggeriti; non stime di volume globale |
| Evergreen | growth_evergreen | Video pubblici di almeno 90 giorni; confronto 28 giorni vs precedenti 28 |
| Monetizzazione | growth_rank | REVENUE/RPM, EUR, CPM opzionale, denominatore engagedViews per Short |
| Conversione | growth_rank | SUBSCRIBERS/CONVERSION; classifiche per formato |
| Retention | growth_retention, growth_timed_transcript | Segmenti, cali e cue temporizzati per revisione script |
| Playlist | growth_playlists, growth_playlist_items, growth_playlist_suggestions | Inventario e candidati non presenti; verifica editoriale |
| Playlist scrittura | growth_prepare_playlist_create/add/move, growth_apply_change | Creazione, aggiunta, ordinamento di un singolo elemento per bozza |
| Internazionalizzazione | growth_localization_context, growth_prepare_localization, growth_apply_change | Traduzioni di titolo/descrizione senza sovrascrivere localizzazioni esistenti |
| Sottotitoli | growth_caption_tracks, growth_timed_transcript, growth_prepare_translated_caption, growth_apply_caption | Nuova traccia VTT con cue e timestamp identici alla sorgente |
| Internal linking / affiliate | growth_related, growth_product_context, growth_prepare_links | Link reali verificati, disclosure affiliazione, nuova bozza DESCRIPTION |
| Capitoli | growth_caption_tracks, growth_timed_transcript, growth_prepare_chapters | Timestamp reali, 0:00, minimo tre capitoli e durata minima 10 s |

Tutti i nomi sopra hanno il prefisso `chewbecca_`. Per titoli, copertine e descrizioni si continua a usare lo storico e l'approvazione già implementati. In particolare i link e i capitoli si applicano tramite `chewbecca_apply_video_optimization`, non tramite la nuova azione playlist/localizzazione. La descrizione originale viene riletta e confrontata prima della creazione della bozza; il cooldown editoriale esistente rimane attivo.

## Sicurezza e limiti

- Le nuove scritture playlist/localizzazione/sottotitoli necessitano di scope MCP shorts:write, Google youtube.force-ssl, anteprima esatta e conferma monouso. Le bozze nuove sono in memoria, massimo 30 minuti; al riavvio scadono. Il dry-run globale app.performance.dry-run non è alterato.
- Le scritture non vengono ritentate automaticamente; in caso di esito incerto rileggere Google. Il video e la playlist devono appartenere al canale autenticato. Le playlist nascono private salvo richiesta esplicita.
- Le nuove localizzazioni non sovrascrivono altre lingue. Se defaultLanguage manca, la lingua sorgente deve essere esplicitata. YouTube può rifiutare l'ordinamento se la playlist non usa ordine manuale.
- I sottotitoli richiedono una traccia sorgente effettivamente scaricabile. Limiti: 512 KB download, 32 KB traduzione. I timestamp vengono verificati, non inferiti. L'upload accettato può richiedere elaborazione; verificare status tramite caption_tracks.
- Le classificate pubbliche escludono dati assenti; la copertura aggregata Google non è garantita, gli ultimi tre giorni non si usano. Catalogo massimo 2000 video per formato; risultati massimo 100. Le corrispondenze lessicali di playlist e link sono candidati, non prove di pertinenza.
- L'assistente traduce, analizza e formula le proposte; il server non inventa timestamp, ASIN, tag affiliati o prodotti. Usare soltanto link Amazon verificati dal titolare e prodotti effettivamente citati. Il dominio ammesso non certifica l'affiliazione o disponibilità.
- Non è esposta un'API pubblica per tag Shopping, inserimento schermate finali o test A/B nativi; non si usano endpoint privati o automazioni browser. Nessuna pubblicazione o modifica automatica del canale in fase di rilascio.

## Test e rilascio

`mvn -B -Dtest=ChannelGrowthTest test` controlla validazione capitoli, host affiliati, timestamp, conferma monouso, dry-run e conservazione delle localizzazioni. Il Dockerfile include la suite nella build Render, insieme ai test già configurati.

Dopo deploy verificare health, elenco strumenti MCP e almeno una query di sola lettura. Per i workflow di scrittura usare prima dry-run; il rilascio non autorizza alcuna modifica editoriale reale. Un client MCP già connesso potrebbe dover aggiornare la lista degli strumenti.
