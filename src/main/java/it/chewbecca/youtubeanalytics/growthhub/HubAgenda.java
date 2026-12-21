package it.chewbecca.youtubeanalytics.growthhub;

import java.time.*;
import java.util.*;

final class HubAgenda {
    static final ZoneId ROME = ZoneId.of("Europe/Rome");
    record Slot(String id, int day, String time, String title, String detail) {
        // The labels and push reminders use the same local calendar.
        boolean due(ZonedDateTime now) {
            if(day==0)return false; // event-driven, never a fixed-time reminder
            var local = now.withZoneSameInstant(ROME);
            if (local.getDayOfWeek().getValue() != day) return false;
            var at = local.toLocalDate().atTime(LocalTime.parse(time)).atZone(ROME);
            return !local.isBefore(at) && local.isBefore(at.plusMinutes(id.equals("QUIZ") ? 900 : 15));
        }
    }

    static LocalDate week(Instant now) {
        return GrowthHubCoordinator.weekKey(now.atZone(ROME).toLocalDate());
    }

    static Instant expires(LocalDate monday) {
        return monday.plusWeeks(1).atStartOfDay(ROME).toInstant();
    }

    static List<Slot> forMember(String member, GrowthHubStore.Schedule s) {
        if ("filippo".equals(member)) return List.of(
            new Slot("QUIZ",1,"09:00","Quiz Star Wars","Quattro domande da copiare su Instagram. Ricevi l’avviso quando sono pronte."),
            new Slot("QUIZ_END",7,"23:59","Scadenza dei quiz","Ultimo minuto utile. Da mezzanotte le domande spariscono."));
        if ("pietro".equals(member)) return List.of(
            new Slot("REPORT",s.day(),s.reportTime().toString(),"Storie Instagram","Controlla gli orari consigliati per i prossimi sette giorni."));
        if("matteo-segalla".equals(member))return List.of();
        String work = switch (member) {
            case "matteo-galli" -> "Controlla commenti, playlist, rendimento, monetizzazione e proposte per il canale.";
            case "nicola" -> "Controlla titoli, descrizioni, capitoli e link.";
            default -> "Controlla le proposte sui video e le caption dei Reel.";
        };
        var slots=new ArrayList<>(java.util.stream.Stream.of(
            new Slot("REPORT",s.day(),s.reportTime().toString(),"Report settimanale","Si apre la settimana di lavoro."),
            new Slot("RECENT",1,"17:20","Video degli ultimi 28 giorni",work),
            new Slot("RESULTS",1,"18:30","Risultati delle modifiche","Apri Report per i confronti disponibili."),
            new Slot("MID",3,"17:20","Video da 28 giorni a 4 mesi",work),
            new Slot("HISTORICAL",4,"17:20","Catalogo oltre i 4 mesi",work),
            new Slot("EXECUTION",s.executionDay(),s.executionTime().toString(),"Esecuzione delle modifiche","Approva prima di questo orario. Si eseguono solo le modifiche approvate."),
            new Slot("EXPIRY",s.editorialExpiryDay(),s.editorialExpiryTime().toString(),"Scadenza delle proposte","Si chiudono le proposte rimaste in sospeso."))
            .sorted(Comparator.comparingInt(Slot::day).thenComparing(Slot::time)).toList());
        if("matteo-galli".equals(member))slots.add(new Slot("NEW_YOUTUBE_VIDEO",0,"","Nuovo video su YouTube","Ricevi un avviso quando viene pubblicato un video o uno Short sul canale."));
        return List.copyOf(slots);
    }
}
