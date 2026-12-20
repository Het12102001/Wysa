package com.mindreflect.admin;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AdminAnalytics {
    enum Cadence { ALL, WEEKLY, MONTHLY }
    enum Channel { ALL, IN_APP, EMAIL }
    enum State { AVAILABLE, NOT_TRACKED, INSUFFICIENT, SUPPRESSED }
    record Value(Double value, State state, Long numerator, Long denominator) { }
    record Metric(String label, Value current, Value previous, String unit, String definition) { }
    record Point(String label, Value first, Value second) { }
    record Chart(String title, String first, String second, String kind, List<Point> points) { }
    record Cell(String text, Value value) { }
    record Table(String title, List<String> columns, List<List<Cell>> rows, boolean heatmap) { }
    record Step(String label, Value count, Value conversion, Value dropOff) { }
    record Funnel(String title, List<Step> steps, String definition) { }
    record Dashboard(String section, AnalyticsWindow range, AnalyticsWindow previousRange, Instant trackingSince,
                     List<Metric> metrics, List<Chart> charts, List<Table> tables, List<Funnel> funnels, List<String> notes) { }

    private static final int MIN_GROUP = 5;
    private final AnalyticsQueries queries;

    AdminAnalytics(AnalyticsQueries queries) { this.queries = queries; }

    @Transactional(readOnly = true,isolation = Isolation.REPEATABLE_READ,timeout = 12)
    Dashboard overview(AnalyticsWindow window) {
        Instant tracking = queries.trackingSince();
        AnalyticsWindow previous = window.previous();
        var current = overviewValues(window, tracking);
        var prior = overviewValues(previous, tracking);
        var metrics = new ArrayList<Metric>();
        for (int index = 0; index < current.size(); index++) {
            var metric = current.get(index);
            metrics.add(new Metric(metric.label(), metric.current(), prior.get(index).current(), metric.unit(), metric.definition()));
        }
        return new Dashboard("overview", window, previous, tracking, metrics,
                List.of(registrationChart("Registrations by day", "Registrations", queries.registrations(window), day -> day, false)),
                List.of(),List.of(),List.of(
                "Activity and report adoption describe participants who opted into product analytics.",
                "Review activation alongside onboarding and report adoption alongside discoverability. These signals describe product use."));
    }

    @Transactional(readOnly = true,isolation = Isolation.REPEATABLE_READ,timeout = 12)
    Dashboard section(String section,AnalyticsWindow window,Cadence cadence,Channel channel) {
        Instant tracking = queries.trackingSince();
        return switch(section) {
            case "acquisition" -> acquisition(window,tracking);
            case "activation" -> activation(window,tracking);
            case "engagement" -> engagement(window,tracking);
            case "retention" -> retention(window,tracking);
            case "features" -> features(window,tracking);
            case "reports","funnels" -> reports(section,window,tracking,cadence);
            case "notifications" -> notifications(window,tracking,cadence,channel);
            case "ai-performance" -> ai(window,tracking);
            default -> throw new ApiRequestException(404,"ADMIN_ANALYTICS_NOT_FOUND","Analytics section not found.");
        };
    }

    private List<Metric> overviewValues(AnalyticsWindow window,Instant tracking) {
        var accounts=queries.acquisition(window);
        var active=queries.active(window);
        var activation=queries.activation(window,tracking);
        var weekly=queries.reports(window,"WEEKLY");
        var monthly=queries.reports(window,"MONTHLY");
        var feedback=queries.feedback(window,"ALL");
        var ai=queries.ai(window).getFirst();
        return List.of(
                metric("Total registered users",value(accounts.total()),"count","Existing user accounts registered before the period end."),
                metric("New registrations",value(accounts.added()),"count","Surviving user accounts registered in the selected period."),
                metric("Daily active users",rolling(active.daily(),window,tracking,1),"count","Unique measured participants active on the last completed UTC day."),
                metric("Weekly active users",rolling(active.weekly(),window,tracking,7),"count","Unique measured participants active within the last seven UTC days."),
                metric("Monthly active users",rolling(active.monthly(),window,tracking,30),"count","Unique measured participants active within the last 30 UTC days."),
                metric("Activation rate",activityRate(activation.activated(),activation.mature(),window,tracking),"percent","Activated participants divided by mature, measured registration cohort members."),
                metric("Observed weekly report adoption",activityRate(weekly.opened(),weekly.eligible(),window,tracking),"percent","Opened weekly opportunities divided by observed eligible weekly person-periods."),
                metric("Observed monthly report adoption",activityRate(monthly.opened(),monthly.eligible(),window,tracking),"percent","Opened monthly opportunities divided by observed eligible monthly person-periods."),
                metric("Report helpfulness",activityRate(feedback.helpful(),feedback.votes(),window,tracking),"percent","Current helpful votes divided by current votes for measured, readable reports."),
                metric("AI generation success",operationalRate(ai.success(),ai.attempts(),window,tracking),"percent","Valid outputs divided by completed measured AI calls across features.")
        );
    }

    private Dashboard acquisition(AnalyticsWindow window,Instant tracking) {
        var current=queries.acquisition(window);
        var previous=queries.acquisition(window.previous());
        var days=queries.registrations(window);
        return dashboard("acquisition",window,tracking,List.of(
                new Metric("New registrations",value(current.added()),value(previous.added()),"count","User accounts created in the UTC range."),
                new Metric("Total registered users",value(current.total()),value(previous.total()),"count","Surviving registered users at the end of each range.")),
                List.of(registrationChart("Daily registrations","Registrations",days,day->day,false),
                        registrationChart("Weekly registrations","Registrations",days,day->day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),false),
                        registrationChart("Monthly registrations","Registrations",days,day->day.withDayOfMonth(1),false),
                        registrationChart("Cumulative registration trend","Registered users",days,day->day,true)),
                List.of(),List.of(),List.of("Weekly and monthly totals include the portions inside the selected dates. Acquisition source data is unavailable."));
    }

    private Chart registrationChart(String title,String label,List<AnalyticsQueries.RegistrationDay> days,
            Function<LocalDate,LocalDate> bucket,boolean total) {
        var values=new LinkedHashMap<LocalDate,Long>();
        for (var day : days) {
            if (total) values.put(bucket.apply(day.day()), day.total());
            else values.merge(bucket.apply(day.day()),day.added(),Long::sum);
        }
        return new Chart(title,label,null,total?"line":"bar",values.entrySet().stream()
                .map(entry->new Point(entry.getKey().toString(),value(entry.getValue()),null)).toList());
    }

    private Dashboard activation(AnalyticsWindow window,Instant tracking) {
        var cohort=queries.activation(window,tracking);
        var previous=queries.activation(window.previous(),tracking);
        long registrations=queries.acquisition(window).added();
        return dashboard("activation",window,tracking,List.of(
                metric("New registrations",value(registrations),"count","All surviving user registrations in the range."),
                metric("Mature participants",measured(cohort.mature(),window,tracking),"count","Opted-in registrants with a full seven-day window before the range end."),
                metric("Onboarding acknowledged",measured(cohort.acknowledged(),window,tracking),"count","Mature participants who recorded required privacy acknowledgement within seven days."),
                metric("Activated users",measured(cohort.activated(),window,tracking),"count","Mature participants who acknowledged privacy and sent a persisted chat message or saved a check-in within seven days."),
                new Metric("Activation rate",activityRate(cohort.activated(),cohort.mature(),window,tracking),
                        activityRate(previous.activated(),previous.mature(),window.previous(),tracking),"percent","Activated participants divided by mature participants."),
                metric("Mean time to activation",cohort.activated()>=MIN_GROUP?numeric(cohort.hours()):unavailable(State.INSUFFICIENT),
                        "hours","Hours from registration to the first qualifying action among measured activations.")),
                List.of(),List.of(),List.of(funnel("Activation funnel",window,tracking,
                        List.of("Mature participants","Privacy acknowledged","Activated"),
                        List.of(cohort.mature(),cohort.acknowledged(),cohort.activated()),
                        "Every stage uses the same mature, opted-in registration cohort.")),
                List.of("The backend records privacy acknowledgement as its observable onboarding milestone.",
                        "A lower completion rate can guide a review of the onboarding flow. Incomplete seven-day windows are excluded."));
    }

    private Dashboard engagement(AnalyticsWindow window,Instant tracking) {
        var active=queries.active(window);
        var previous=queries.active(window.previous());
        var days=queries.activity(window);
        return dashboard("engagement",window,tracking,List.of(
                new Metric("DAU",rolling(active.daily(),window,tracking,1),rolling(previous.daily(),window.previous(),tracking,1),"count","Unique meaningful actors in the last completed UTC day."),
                new Metric("WAU",rolling(active.weekly(),window,tracking,7),rolling(previous.weekly(),window.previous(),tracking,7),"count","Unique meaningful actors in the last seven UTC days."),
                new Metric("MAU",rolling(active.monthly(),window,tracking,30),rolling(previous.monthly(),window.previous(),tracking,30),"count","Unique meaningful actors in the last 30 UTC days."),
                metric("DAU / MAU",full(window,tracking,30)?rate(active.daily(),active.monthly(),true):unavailable(State.NOT_TRACKED),"percent","Daily active users divided by monthly active users at the same UTC cutoff."),
                metric("WAU / MAU",full(window,tracking,30)?rate(active.weekly(),active.monthly(),true):unavailable(State.NOT_TRACKED),"percent","Weekly active users divided by monthly active users at the same UTC cutoff.")),
                List.of(new Chart("Daily activity and returning users","Active users","Returning users","line",days.stream()
                        .map(day->new Point(day.day().toString(),day.day().isBefore(coverageDay(tracking))?unavailable(State.NOT_TRACKED):protect(day.active()),
                                day.day().minusDays(30).isBefore(coverageDay(tracking))?unavailable(State.NOT_TRACKED):protect(day.returning()))).toList())),
                List.of(),List.of(),List.of("Activity comes from saved chat turns and check-ins, completed insights, explicit report reads, first feedback votes, and notification reads or actions.",
                        "Returning users acted on that UTC day and on at least one of the preceding 30 UTC days."));
    }

    private Dashboard retention(AnalyticsWindow window,Instant tracking) {
        var grouped=new LinkedHashMap<LocalDate,List<AnalyticsQueries.Retention>>();
        for (var row:queries.retention(window,tracking)) grouped.computeIfAbsent(row.week(),key->new ArrayList<>()).add(row);
        List<String> labels=List.of("Day 1","Day 7","Day 30","Week 1","Week 4");
        var rows=grouped.entrySet().stream().map(entry->{
            var cells=new ArrayList<Cell>();
            cells.add(text(entry.getKey().toString()));
            for (String label:labels) {
                var cell=entry.getValue().stream().filter(item->item.label().equals(label)).findFirst().orElseThrow();
                cells.add(number(cell.mature()==0?unavailable(State.INSUFFICIENT):rate(cell.returning(),cell.mature(),true)));
            }
            return List.copyOf(cells);
        }).toList();
        var aggregate=new ArrayList<Metric>();
        for (String label:labels) {
            long n=0,d=0;
            for (var cohort:grouped.values()) for (var item:cohort) if (label.equals(item.label())) { n+=item.returning(); d+=item.mature(); }
            aggregate.add(metric(label+" retention",activityRate(n,d,window,tracking),"percent","Returning participants divided by mature, measured registrations for "+label.toLowerCase(Locale.ROOT)+"."));
        }
        return dashboard("retention",window,tracking,aggregate,List.of(),List.of(new Table("Registration cohorts",
                List.of("UTC week","Day 1","Day 7","Day 30","Week 1","Week 4"),rows,true)),List.of(),
                List.of("Day retention uses the UTC calendar day after registration. Week 1 covers days 7–13 and Week 4 covers days 28–34.",
                        "Only participants whose observation window has ended contribute. Small cells are suppressed."));
    }

    private Dashboard features(AnalyticsWindow window,Instant tracking) {
        var facts=queries.features(window).stream().collect(java.util.stream.Collectors.toMap(AnalyticsQueries.Feature::name,Function.identity()));
        var rows=new ArrayList<List<Cell>>();
        for (String feature:List.of("CHAT","MOOD","INSIGHTS","WEEKLY","MONTHLY","NOTIFICATIONS","FEEDBACK")) {
            var item=facts.get(feature);
            boolean known=tracked(window,tracking);
            Value count=known?protect(item.users()):unavailable(State.NOT_TRACKED);
            rows.add(List.of(text(featureLabel(feature)),number(count),
                    number(known?rate(item.users(),item.eligible(),true):unavailable(State.NOT_TRACKED)),
                    number(known?(item.users()==0?value(0):uses(item.users(),item.uses())):unavailable(State.NOT_TRACKED)),
                    number(known?protect(item.repeated()):unavailable(State.NOT_TRACKED))));
        }
        var trends=queries.featureTrend(window).stream().collect(java.util.stream.Collectors.groupingBy(
                AnalyticsQueries.FeatureTrend::feature,LinkedHashMap::new,java.util.stream.Collectors.toList()));
        var charts=trends.entrySet().stream().map(entry->new Chart(featureLabel(entry.getKey())+" by UTC week","Unique users",null,"bar",
                entry.getValue().stream().map(point->new Point(point.week().toString(),protect(point.users()),null)).toList())).toList();
        return dashboard("features",window,tracking,List.of(),charts,List.of(new Table("Core feature participation",
                List.of("Feature","Unique users","Adoption %","Recorded uses","Repeat users"),rows,false)),List.of(),
                List.of("Feature rates use opted-in members with acknowledged privacy at the cutoff. Chat and insights also require the relevant grants.",
                        "Weekly and monthly feature readership uses a population denominator here. Report analytics uses observed eligible person-periods.",
                        "Usage frequency reflects the events captured by each feature, such as one report read per UTC day."));
    }

    private Dashboard reports(String section,AnalyticsWindow window,Instant tracking,Cadence cadence) {
        var facts=queries.reports(window,cadence.name());
        var feedback=queries.feedback(window,cadence.name());
        var operations=queries.operations(window,"REPORT",cadence.name(),"ALL");
        var prior=queries.reports(window.previous(),cadence.name());
        var metrics=List.of(
                metric("Observed eligible periods",measured(facts.eligible(),window,tracking),"count","Distinct measured person, cadence, and period combinations first observed eligible."),
                metric("Report availability",measured(facts.available(),window,tracking),"count","Observed periods with a measured report saved or opened before cutoff."),
                new Metric("Observed adoption",activityRate(facts.opened(),facts.eligible(),window,tracking),
                        activityRate(prior.opened(),prior.eligible(),window.previous(),tracking),"percent","Opened report periods divided by observed eligible periods."),
                metric("Generation requests",operational(sum(operations,"REQUESTED"),window,tracking),"count","Accepted jobs, including explicit retries."),
                metric("Reports saved",measured(facts.generated(),window,tracking),"count","Observed eligible periods with a saved report."),
                metric("Statistics-only reports",measured(facts.statistics(),window,tracking),"count","Saved reports for which no narrative inputs were available."),
                metric("Failed attempts",operational(sum(operations,"FAILED")+sumExcept(operations,"COMPLETED","PERSONALIZED","STATISTICS_ONLY"),window,tracking),"count","Provider, validation, and worker failures. A report may still contain statistics."),
                metric("Consent or account cancellations",operational(operations.getOrDefault("CANCELLED:CONSENT_OR_ACCOUNT",0L),window,tracking),"count","Attempts discarded because authorization changed."),
                metric("Stale-source or claim cancellations",operational(operations.getOrDefault("CANCELLED:STALE_SOURCE",0L),window,tracking),"count","Attempts discarded after source or claim changes."),
                metric("Reports opened",measured(facts.opened(),window,tracking),"count","Unique measured report periods opened."),
                metric("Reports revisited",measured(facts.returned(),window,tracking),"count","Measured periods with a qualifying return after opening."),
                metric("Feedback received",measured(feedback.votes(),window,tracking),"count","Current votes for readable measured reports generated in range."),
                metric("Helpful votes",measured(feedback.helpful(),window,tracking),"count","Current positive votes of four or higher."),
                metric("Not-helpful votes",measured(feedback.votes()-feedback.helpful(),window,tracking),"count","Current votes below four."),
                metric("Helpfulness rate",activityRate(feedback.helpful(),feedback.votes(),window,tracking),"percent","Helpful current votes divided by all current votes."),
                metric("Feedback response rate",activityRate(feedback.votes(),feedback.generated(),window,tracking),"percent","Readable reports with current votes divided by readable reports generated in range."));
        var funnels=List.of(funnel("Report conversion",window,tracking,List.of("Eligible period","Report opened","Meaningful engagement","Feedback submitted"),
                        List.of(facts.eligible(),facts.opened(),facts.engaged(),facts.funnelFeedback()),
                        "One measured person-period per stage. Coverage or comparison interaction must follow opening, with feedback after engagement."),
                funnel("AI reflection conversion",window,tracking,List.of("Observed AI eligibility","AI generation requested","AI generation completed","AI reflection viewed"),
                        List.of(facts.aiEligible(),facts.aiRequested(),facts.aiCompleted(),facts.aiViewed()),
                        "Scoped inputs establish AI eligibility when a worker prepares an authorized request. Every subsequent stage uses that same person-period."));
        var notes=List.of("Observed eligibility covers dashboard and generation checks and qualifying reminder scans. Coverage across all eligible accounts is unavailable.",
                "A low feedback response rate limits what helpfulness results can say about all report readers.");
        return dashboard(section,window,tracking,section.equals("funnels")?List.of():metrics,List.of(),List.of(),funnels,notes);
    }

    private Dashboard notifications(AnalyticsWindow window,Instant tracking,Cadence cadence,Channel channel) {
        var facts=queries.notifications(window,cadence.name(),channel.name());
        var operations=queries.operations(window,"NOTIFICATION",cadence.name(),channel.name());
        var email=queries.operations(window,"NOTIFICATION",cadence.name(),"EMAIL");
        long eligible=sum(operations,"ELIGIBLE");
        long attempts=sum(email,"EMAIL_ATTEMPTED");
        long accepted=sum(email,"EMAIL_ACCEPTED");
        boolean retained=!window.start().isBefore(window.asOf().minusDays(89));
        long clicks=channel==Channel.EMAIL?facts.emailActions():channel==Channel.IN_APP?facts.inAppActions():facts.inAppActions()+facts.emailActions();
        long available=channel==Channel.EMAIL?facts.emailAvailable():channel==Channel.IN_APP?facts.inApp():facts.inApp()+facts.emailAvailable();
        return dashboard("notifications",window,tracking,List.of(
                metric("Observed eligible opportunities",operational(eligible,window,tracking),"count","Eligible reminder decisions recorded by the scheduler."),
                metric("In-app notifications created",retained?protect(facts.inApp()):unavailable(State.INSUFFICIENT),"count","In-app items created in the selected cohort."),
                metric("Notifications read",retained?protect(facts.read()):unavailable(State.INSUFFICIENT),"count","In-app items with a first read in the selected cohort by the cutoff."),
                metric("Notification actions clicked",retained?protect(clicks):unavailable(State.INSUFFICIENT),"count","First recorded action per reminder and selected channel."),
                metric("Attributed report opens",retained?protect(facts.attributed()):unavailable(State.INSUFFICIENT),"count","One matched open after a notification action."),
                metric("Email delivery attempts",channel==Channel.IN_APP?unavailable(State.INSUFFICIENT):operational(attempts,window,tracking),"count","Email group dispatches, including retries."),
                metric("Emails accepted by provider",channel==Channel.IN_APP?unavailable(State.INSUFFICIENT):operational(accepted,window,tracking),"count","Provider acceptance of email groups."),
                metric("Email failed outcomes",channel==Channel.IN_APP?unavailable(State.INSUFFICIENT):operational(sum(email,"EMAIL_FAILED"),window,tracking),"count","Recorded failed or uncertain mail outcomes."),
                metric("Email and in-app opt-outs",cadence==Cadence.ALL?operational(sum(operations,"EMAIL_OPT_OUT")+sum(operations,"CHANNEL_OPT_OUT"),window,tracking):unavailable(State.INSUFFICIENT),"count","Recorded channel disable actions, across report cadences."),
                metric("Suppressed opportunities",operational(sum(operations,"SUPPRESSED"),window,tracking),"count","Scheduler or delivery decisions suppressed by eligibility, quiet hours, or settings."),
                metric("In-app coverage",retained&&channel!=Channel.EMAIL?activityRate(facts.inApp(),
                        sum(queries.operations(window,"NOTIFICATION",cadence.name(),"IN_APP"),"ELIGIBLE"),window,tracking)
                        :unavailable(State.INSUFFICIENT),"percent","In-app items divided by observed in-app eligible decisions."),
                metric("In-app read rate",retained?rate(facts.read(),facts.inApp(),true):unavailable(State.INSUFFICIENT),"percent","Read in-app items divided by available in-app items."),
                metric("Click-through rate",retained?rate(clicks,available,true):unavailable(State.INSUFFICIENT),"percent","Unique channel clicks divided by available items for those channels."),
                metric("Report conversion rate",retained?rate(facts.attributed(),clicks,true):unavailable(State.INSUFFICIENT),"percent","Attributed report opens divided by unique channel actions."),
                metric("Email provider acceptance rate",channel==Channel.IN_APP?unavailable(State.INSUFFICIENT):operationalRate(accepted,attempts,window,tracking),"percent","Provider-accepted email groups divided by attempted deliveries."),
                metric("Channel opt-out rate",unavailable(State.NOT_TRACKED),"percent","The enabled-user population at the start of a historical window is unavailable.")),
                List.of(),List.of(),List.of(),List.of("Email groups spanning both report cadences are included in the combined view. Historical notification rows expire after 90 days.",
                        "Provider acceptance is a handoff signal. Opening and opt-out rates are observational measures."));
    }

    private Dashboard ai(AnalyticsWindow window,Instant tracking) {
        var results=queries.ai(window);
        var total=results.getFirst();
        var old=queries.ai(window.previous()).getFirst();
        var rows=results.stream().filter(item->!item.scope().equals("ALL")).map(item->List.of(
                text(featureLabel(item.scope())),number(value(item.attempts())),number(value(item.success())),
                number(value(item.attempts()-item.success())),number(latency(item,item.average())),number(latency(item,item.median())),
                number(latency(item,item.p95())),number(value(item.timeouts())),number(value(item.limited())),number(value(item.invalid())),
                number(value(item.retries())))).toList();
        return dashboard("ai-performance",window,tracking,List.of(
                metric("Measured AI requests",operational(total.attempts(),window,tracking),"count","Completed provider calls and related output validation attempts."),
                metric("Successful requests",operational(total.success(),window,tracking),"count","Calls that passed their feature's response validation."),
                metric("Failed requests",operational(total.attempts()-total.success(),window,tracking),"count","Provider, timeout, rate-limit, or validation failures."),
                new Metric("AI success rate",operationalRate(total.success(),total.attempts(),window,tracking),
                        operationalRate(old.success(),old.attempts(),window.previous(),tracking),"percent","Valid outputs divided by completed measured calls."),
                metric("Average latency",latency(total,total.average()),"ms","Average provider and validation duration."),
                metric("Median latency",latency(total,total.median()),"ms","50th percentile provider and validation duration."),
                metric("P95 latency",latency(total,total.p95()),"ms","95th percentile provider and validation duration.")),
                List.of(),List.of(new Table("AI performance by feature",
                List.of("Feature","Calls","Successful","Failed","Mean ms","Median ms","P95 ms","Timeouts","Rate limits","Invalid output","Retries"),rows,false)),
                List.of(),List.of("Latency requires five recorded attempts. Results begin with instrumentation; previous latency history is unavailable.",
                        "Validation failures can guide a review of structured output. Consent cancellations are counted with report lifecycle outcomes."));
    }

    private static Dashboard dashboard(String section,AnalyticsWindow window,Instant tracking,List<Metric> metrics,
            List<Chart> charts,List<Table> tables,List<Funnel> funnels,List<String> notes) {
        return new Dashboard(section,window,window.previous(),tracking,metrics,charts,tables,funnels,notes);
    }

    private static Funnel funnel(String label,AnalyticsWindow window,Instant tracking,List<String> names,List<Long> counts,String definition) {
        var items=new ArrayList<Step>();
        for (int index=0;index<counts.size();index++) {
            long count=counts.get(index);
            long previous=index==0?0:counts.get(index-1);
            Value conversion=index==0?unavailable(State.INSUFFICIENT):activityRate(count,previous,window,tracking);
            Value drop=index==0?unavailable(State.INSUFFICIENT):activityRate(previous-count,previous,window,tracking);
            items.add(new Step(names.get(index),measured(count,window,tracking),conversion,drop));
        }
        return new Funnel(label,List.copyOf(items),definition);
    }

    private static Metric metric(String label,Value value,String unit,String definition) {
        return new Metric(label,value,null,unit,definition);
    }

    private static String featureLabel(String feature) {
        return switch(feature) {
            case "CHAT" -> "AI chatbot";
            case "MOOD" -> "Mood check-ins";
            case "INSIGHTS" -> "Conversation insights";
            case "WEEKLY" -> "Weekly reports";
            case "MONTHLY" -> "Monthly reports";
            case "NOTIFICATIONS" -> "Notification center";
            case "FEEDBACK" -> "Report feedback";
            default -> feature;
        };
    }

    private static Cell text(String label) { return new Cell(label,null); }
    private static Cell number(Value value) { return new Cell(null,value); }
    private static Value unavailable(State state) { return new Value(null,state,null,null); }
    private static Value value(long n) { return new Value((double)n,State.AVAILABLE,null,null); }
    private static Value numeric(Double n) {
        return n==null?unavailable(State.INSUFFICIENT):new Value(Math.round(n*10.0)/10.0,State.AVAILABLE,null,null);
    }
    private static Value protect(long n) { return n>0&&n<MIN_GROUP?unavailable(State.SUPPRESSED):value(n); }
    private static Value uses(long users,long uses) { return users<MIN_GROUP?unavailable(State.SUPPRESSED):value(uses); }
    private static Value latency(AnalyticsQueries.Ai item,Double ms) {
        return item.attempts()<MIN_GROUP?unavailable(State.INSUFFICIENT):numeric(ms);
    }

    static Value rate(long n,long d,boolean sensitive) {
        if (d<=0 || n>d || n<0) return unavailable(State.INSUFFICIENT);
        if (sensitive && (d<MIN_GROUP || (n>0&&n<MIN_GROUP) || (d-n>0&&d-n<MIN_GROUP))) {
            return unavailable(State.SUPPRESSED);
        }
        return new Value(Math.round(1000.0*n/d)/10.0,State.AVAILABLE,n,d);
    }

    private static boolean tracked(AnalyticsWindow window,Instant tracking) {
        return window.end().isAfter(tracking.atZone(ZoneOffset.UTC).toLocalDate());
    }
    private static LocalDate coverageDay(Instant tracking) { return tracking.atZone(ZoneOffset.UTC).toLocalDate().plusDays(1); }
    private static boolean full(AnalyticsWindow w,Instant t,int days) { return !w.end().minusDays(days).isBefore(coverageDay(t)); }
    private static Value rolling(long n,AnalyticsWindow w,Instant t,int days) {
        return full(w,t,days)?protect(n):unavailable(State.NOT_TRACKED);
    }
    private static Value measured(long n,AnalyticsWindow w,Instant t) { return tracked(w,t)?protect(n):unavailable(State.NOT_TRACKED); }
    private static Value operational(long n,AnalyticsWindow w,Instant t) { return tracked(w,t)?value(n):unavailable(State.NOT_TRACKED); }
    private static Value activityRate(long n,long d,AnalyticsWindow w,Instant t) {
        return tracked(w,t)?rate(n,d,true):unavailable(State.NOT_TRACKED);
    }
    private static Value operationalRate(long n,long d,AnalyticsWindow w,Instant t) {
        return tracked(w,t)?rate(n,d,false):unavailable(State.NOT_TRACKED);
    }
    private static long sum(Map<String,Long> counts,String event) { return sumExcept(counts,event); }
    private static long sumExcept(Map<String,Long> counts,String event,String... outcomes) {
        return counts.entrySet().stream().filter(entry->entry.getKey().startsWith(event+":")
                && java.util.Arrays.stream(outcomes).noneMatch(outcome->entry.getKey().equals(event+":"+outcome)))
                .mapToLong(Map.Entry::getValue).sum();
    }
}
