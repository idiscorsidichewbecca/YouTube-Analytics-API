package it.chewbecca.youtubeanalytics.growthhub;

import java.time.OffsetDateTime;
import java.util.Set;

/** Presentation of durable task state; no raw provider errors or credentials are exposed. */
public record GrowthHubTaskFeedback(String approvalStatus,String executionStatus,String label,
                                    String message,boolean attentionRequired) {
    public static GrowthHubTaskFeedback of(String kind,String state,OffsetDateTime decidedAt,String code) {
        boolean manual="MANUAL".equals(kind);
        String approval=switch(state) {
            case "PENDING" -> "PENDING";
            case "REJECTED" -> "REJECTED";
            case "EXPIRED" -> decidedAt==null?"PENDING":"APPROVED";
            default -> "APPROVED";
        };
        String reason=code==null?"":code;
        return switch(state) {
            case "PENDING" -> new GrowthHubTaskFeedback(approval,"WAITING_APPROVAL","Da approvare","Valuta la proposta prima di autorizzarla.",false);
            case "REJECTED" -> new GrowthHubTaskFeedback(approval,"NOT_PLANNED","Rifiutata","Non verrà eseguita.",false);
            case "APPROVED" -> manual
                    ? new GrowthHubTaskFeedback(approval,"MANUAL_PENDING","Da svolgere","Completa l’attività manualmente e poi segnala che è terminata.",false)
                    : "API_BUDGET".equals(reason)
                    ? new GrowthHubTaskFeedback(approval,"SCHEDULED","Rinviata per budget API","L’approvazione resta valida. Il Growth Hub riprenderà l’azione quando il budget torna disponibile.",false)
                    : new GrowthHubTaskFeedback(approval,"SCHEDULED","Programmata","La modifica è approvata; sarà elaborata nella finestra prevista se lo scheduler è attivo.",false);
            case "EXECUTING" -> new GrowthHubTaskFeedback(approval,"RUNNING","In esecuzione","Il backend sta elaborando la modifica. Non ripeterla manualmente.",false);
            case "DONE" -> new GrowthHubTaskFeedback(approval,"COMPLETED","Attività completata","Completamento registrato dal responsabile; non implica una modifica automatica su YouTube.",false);
            case "APPLIED" -> new GrowthHubTaskFeedback(approval,"SUCCEEDED","Modifica effettuata",success(kind,reason),false);
            case "DRY_RUN" -> new GrowthHubTaskFeedback(approval,"SIMULATED","Simulazione completata","Controlli preliminari eseguiti. Nessuna nuova modifica è stata inviata.",false);
            case "STALE" -> new GrowthHubTaskFeedback(approval,"BLOCKED","Modifica bloccata",blocked(reason),true);
            case "FAILED" -> new GrowthHubTaskFeedback(approval,"FAILED","Operazione non riuscita",failure(reason),true);
            case "UNKNOWN" -> new GrowthHubTaskFeedback(approval,"NEEDS_REVIEW","Esito da verificare",unknown(reason),true);
            case "EXPIRED" -> new GrowthHubTaskFeedback(approval,"EXPIRED","Finestra scaduta",
                    decidedAt==null?"La proposta non è stata approvata entro i 15 giorni.":manual?"L’attività manuale non è stata completata entro il termine.":"La finestra di esecuzione è terminata senza applicare la modifica. Verifica scheduler, autorizzazioni e disponibilità del servizio; occorre una nuova proposta.",decidedAt!=null);
            default -> new GrowthHubTaskFeedback("UNKNOWN","NEEDS_REVIEW","Stato da verificare","Contatta l’amministratore.",true);
        };
    }

    private static String success(String kind,String code) {
        if(Set.of("ALREADY_APPLIED","RECONCILED").contains(code)) return "La modifica risulta già registrata o è stata riconciliata; non è stata duplicata.";
        return switch(kind) {
            case "VIDEO_THUMBNAIL" -> "YouTube ha accettato la copertina selezionata; le immagini temporanee sono state eliminate.";
            case "VIDEO_TITLE" -> "YouTube ha accettato l’aggiornamento del titolo approvato.";
            case "VIDEO_DESCRIPTION" -> "YouTube ha accettato l’aggiornamento della descrizione approvata.";
            case "COMMENT_REPLY" -> "La pubblicazione della risposta è stata confermata.";
            case "IG_COMMENT_REPLY" -> "Meta ha confermato la risposta al commento Instagram.";
            case "IG_COMMENT_HIDE" -> "Meta ha confermato che il commento è stato nascosto.";
            case "IG_CAPTION_EDIT" -> "Caption aggiornata nella coda locale; non significa che il Reel sia già pubblicato.";
            case "CAPTION_ADD" -> "YouTube ha accettato la traccia tradotta. La disponibilità effettiva sarà verificata nei controlli successivi.";
            case "PLAYLIST_CREATE","PLAYLIST_ADD","PLAYLIST_MOVE" -> "YouTube ha confermato la modifica della playlist.";
            case "LOCALIZATION_ADD" -> "YouTube ha accettato la traduzione del titolo e della descrizione.";

            default -> "L’esecuzione è stata registrata come riuscita.";
        };
    }
    private static String blocked(String code) {
        return switch(code) {
            case "STALE" -> "Il contenuto è cambiato dopo la proposta. Rileggilo e prepara una nuova modifica.";
            case "DRAFT_CHANGED" -> "La bozza non corrisponde più a quella approvata. Serve una nuova proposta.";
            case "COOLDOWN" -> "Il contenuto è stato ottimizzato di recente; attendi la fine del periodo di osservazione.";
            case "ALREADY_REPLIED" -> "Il canale ha già risposto a questo commento. Nessuna risposta aggiuntiva inviata.";
            case "UNREPLYABLE" -> "Il commento non è più disponibile o non accetta risposte.";
            case "OTHER_CHANGE_PENDING","OTHER_BATCH_PENDING" -> "Esiste un altro intervento sullo stesso contenuto. Verificalo prima di procedere.";
            case "CHANNEL_CHANGED" -> "Il canale collegato non coincide con quello della proposta. Contatta l’amministratore.";
            case "UNSUPPORTED_ACTION" -> "Questa operazione non è supportata dall’esecuzione automatica.";
            default -> "I controlli di sicurezza hanno bloccato l’operazione. Riesamina la proposta.";
        };
    }
    private static String failure(String code) {
        return switch(code) {
            case "QUOTA" -> "Quota API YouTube esaurita o limite di richieste raggiunto. Contatta l’amministratore e prepara un nuovo tentativo dopo la verifica.";
            case "NOT_CONNECTED" -> "Il canale YouTube non è collegato. L’amministratore deve ripristinare il collegamento.";
            case "AUTHORIZATION" -> "YouTube ha rifiutato la richiesta per credenziali o permessi insufficienti. Contatta l’amministratore.";
            case "NOT_FOUND" -> "YouTube non ha trovato la risorsa. Verifica che il contenuto sia ancora disponibile.";
            case "NO_OUTCOME" -> "Il servizio non ha restituito un risultato utilizzabile. Controlla lo stato prima di riprovare.";
            default -> "L’operazione non è riuscita. Contatta l’amministratore e verifica il contenuto prima di un nuovo tentativo.";
        };
    }
    private static String unknown(String code) {
        return "INTERRUPTED".equals(code)
                ? "L’elaborazione è stata interrotta. Verifica sulla piattaforma se la modifica è già avvenuta prima di ripeterla."
                : "Non è possibile confermare l’esito. Controlla il contenuto sulla piattaforma prima di riprovare; nessun tentativo automatico verrà duplicato.";
    }
}
