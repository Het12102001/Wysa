import { formatDate, moodAt, moods } from '../mood/moodDisplay.js'
import { MoodTrendChart } from '../mood/MoodTrends.jsx'
import WeeklyFeedback from './WeeklyFeedback.jsx'

const shortDate = { month: 'short', day: 'numeric' }
const percent = (value) => value.toFixed(1) + '%'
const average = (value) => value == null ? 'No check-ins' : value.toFixed(1) + ' / 5'
const count = (value, noun) => value + ' ' + noun + (value === 1 ? '' : 's')

function MonthMood({ mood, month }) {
  return <section className="weekly-card monthly-mood" aria-labelledby="monthly-mood-heading">
    <h2 id="monthly-mood-heading">Mood across the month</h2>
    {mood.recordedDays ? <MoodTrendChart data={mood.dailyTrend} /> : <p className="weekly-note">No mood check-ins were recorded this month.</p>}
    <details className="weekly-coverage">
      <summary>Daily check-ins</summary>
      <ol className="weekly-rows monthly-days">
        {mood.dailyTrend.map(({ date, moodScore }) => <li key={date} className="weekly-row">
          <time dateTime={date}>{formatDate(date, shortDate)}</time>
          <span>{moodAt(moodScore)?.label ?? 'No check-in'}</span>
        </li>)}
      </ol>
    </details>
    {mood.recordedDays > 0 && <>
      <ul className="weekly-distribution" aria-label="Monthly mood distribution">
        {moods.map(({ key, label }) => <li key={key}>{label} <span>{mood.distribution[key]}</span></li>)}
      </ul>
      <details className="weekly-coverage">
        <summary>Highest and lowest recorded days</summary>
        <ul className="weekly-rows">
          <li>Highest recorded score · {mood.highestMood}/5 on {month.highestDays.map(date => formatDate(date, shortDate)).join(', ')}</li>
          <li>Lowest recorded score · {mood.lowestMood}/5 on {month.lowestDays.map(date => formatDate(date, shortDate)).join(', ')}</li>
        </ul>
      </details>
    </>}
  </section>
}

function Breakdown({ weeks, conversationActivity }) {
  return <section className="weekly-card" aria-labelledby="monthly-breakdown-heading">
    <h2 id="monthly-breakdown-heading">Week by week</h2>
    <ol className="monthly-segments">
      {weeks.map(week => <li key={week.start}>
        <h3><time dateTime={week.start}>{formatDate(week.start, shortDate)}</time> – <time dateTime={week.end}>{formatDate(week.end, shortDate)}</time></h3>
        {week.partial && <p className="weekly-note">Partial calendar week</p>}
        <dl className="monthly-segment-metrics">
          <div><dt>Average mood</dt><dd>{average(week.averageMood)}</dd></div>
          <div><dt>Check-ins</dt><dd>{week.checkIns}</dd></div>
          <div><dt>Active days</dt><dd>{week.activeDays}</dd></div>
          {conversationActivity && <div><dt>Conversations</dt><dd>{week.conversations}</dd></div>}
        </dl>
        {week.activeDays === 0 && <p className="weekly-note">No activity was recorded in this segment.</p>}
      </li>)}
    </ol>
  </section>
}

function MonthComparison({ data, track }) {
  const { month, comparison, mood, activity, coverage } = data
  const rates = month.previousComparison
  const diff = comparison.averageDifference
  return <details className="weekly-card weekly-coverage" onToggle={(event) => { if (event.currentTarget.open) track() }}>
    <summary>Compare with the previous month</summary>
    <table className="monthly-comparison">
      <thead><tr><th scope="col">Measure</th><th scope="col">This month</th><th scope="col">Previous month</th></tr></thead>
      <tbody>
        <tr><th scope="row">Check-in days</th><td>{percent(rates.checkInsThisMonth)}</td><td>{percent(rates.checkInsPreviousMonth)}</td></tr>
        <tr><th scope="row">Active days</th><td>{percent(rates.activeThisMonth)}</td><td>{percent(rates.activePreviousMonth)}</td></tr>
        {coverage.includesConversationActivity && <tr><th scope="row">Conversations per 7 days</th>
          <td>{rates.conversationsThisMonth.toFixed(1)}</td><td>{rates.conversationsPreviousMonth.toFixed(1)}</td></tr>}
        {diff != null && <tr><th scope="row">Average mood</th><td>{average(mood.averageMood)}</td><td>{average(comparison.previousAverage)}</td></tr>}
      </tbody>
    </table>
    <p className="weekly-note">{count(mood.recordedDays, 'check-in')} this month and {count(comparison.previousMoodDays, 'check-in')} in the previous month.
      {coverage.includesConversationActivity && ' ' + count(activity.conversations, 'conversation') + ' this month and '
        + count(comparison.previousConversations, 'conversation') + ' in the previous month.'}</p>
    {diff == null ? <p className="weekly-note">An average mood comparison needs at least {comparison.minimumMoodDays} check-in days in each month.</p>
      : <p className="weekly-note">{diff === 0 ? 'The recorded averages were the same.'
        : 'The recorded average changed by ' + (diff > 0 ? '+' : '−') + Math.abs(diff).toFixed(1) + ' points.'}</p>}
    {coverage.includesConversationActivity && (
      <>
        <h3 className="font-semibold">Themes across both months</h3>
        {!month.themeComparisonAvailable && <p className="weekly-note">Both months need at least two eligible conversation insights to compare recurring themes.</p>}
        {month.themeComparisonAvailable && month.themeChanges.length === 0 && <p className="weekly-note">No change in recurring-theme counts was identified in the included insights.</p>}
        {month.themeChanges.length > 0 && <ul className="weekly-rows">
          {month.themeChanges.map(change => <li key={change.theme} className="weekly-row"><span>{change.theme}</span>
            <span className="weekly-note">{change.previousConversations} of {month.previousInsightCount} previously · {change.currentConversations} of {coverage.availableInsights} this month</span>
          </li>)}
        </ul>}
      </>
    )}
  </details>
}

const progressLabels = {
  POSITIVE: 'Positive moments',
  COPING: 'Practices you mentioned',
  GOAL: 'Goals you shared',
}

function Patterns({ evidence }) {
  const themes = evidence.filter(item => item.kind === 'THEME')
  const progress = Object.keys(progressLabels).map(kind => [kind, evidence.filter(item => item.kind === kind)]).filter(([, values]) => values.length > 0)
  return <>
    {themes.length > 0 && <section className="weekly-card">
      <h2>What showed up in your conversations</h2>
      <ul className="weekly-rows">{themes.map(item => <li className="weekly-row" key={item.ref}>
        <span>{item.text}</span><span className="weekly-note">{item.observations > 1 ? 'Recurring · ' : 'One mention · '}{count(item.observations, 'conversation')}</span>
      </li>)}</ul>
    </section>}
    {progress.length > 0 && <section className="weekly-card">
      <h2>Moments and practices to remember</h2>
      <div className="monthly-progress">
        {progress.map(([kind, values]) => <div key={kind}><h3>{progressLabels[kind]}</h3>
          <ul>{values.map(item => <li key={item.ref}>{item.text}</li>)}</ul></div>)}
      </div>
    </section>}
  </>
}

export default function MonthlyReportContents({ report, api, engage, compare }) {
  const data = report.statistics
  const { mood, activity, coverage, month, evidence } = data
  const narrative = report.reflection?.details
  return <>
    <section className="weekly-card" aria-labelledby="monthly-glance-heading">
      <h2 id="monthly-glance-heading">Your month at a glance</h2>
      <dl className="weekly-metrics monthly-metrics">
        <div><dt>Check-ins</dt><dd>{mood.recordedDays} of {mood.totalDays}</dd></div>
        {mood.averageMood != null && <div><dt>Average recorded mood</dt><dd>{average(mood.averageMood)}</dd></div>}
        <div><dt>Check-in consistency</dt><dd>{percent(month.checkInRate)}</dd></div>
        <div><dt>Active days</dt><dd>{activity.activeDays}</dd></div>
        {coverage.includesConversationActivity && <div><dt>Conversations</dt><dd>{activity.conversations}</dd></div>}
      </dl>
      {month.mostFrequentMoods.length > 0 && <p className="weekly-note">Most frequently recorded {month.mostFrequentMoods.length > 1 ? 'moods' : 'mood'} · {
        month.mostFrequentMoods.map(key => moods.find(item => item.key === key)?.label).join(', ')
      }</p>}
    </section>
    <MonthMood mood={mood} month={month} />
    <Breakdown weeks={month.weeks} conversationActivity={coverage.includesConversationActivity} />
    <MonthComparison data={data} track={compare} />
    <Patterns evidence={evidence} />
    {narrative?.reflections.length > 0 && <section className="weekly-card">
      <h2>Patterns to reflect on</h2>
      <p className="weekly-note">AI-generated observations based on eligible conversations.</p>
      <ul className="weekly-rows">{narrative.reflections.map((text, index) => <li key={index}>{text}</li>)}</ul>
    </section>}
    {(narrative?.suggestions.length > 0 || narrative?.question) && <section className="weekly-card">
      <h2>Looking ahead</h2>
      {narrative.suggestions.length > 0 && <ul className="weekly-rows">
        {narrative.suggestions.map(({ title, description }, index) => (
          <li key={index}><h3 className="font-semibold">{title}</h3><p>{description}</p></li>
        ))}
      </ul>}
      {narrative.question && <p className="weekly-question">{narrative.question}</p>}
    </section>}
    <details className="weekly-card weekly-coverage" onToggle={(event) => { if (event.currentTarget.open) engage() }}>
      <summary>Data coverage</summary>
      <p className="weekly-note">This month includes {count(coverage.moodDays, 'recorded mood day')} and {count(coverage.availableInsights, 'eligible conversation insight')}.</p>
      {coverage.includesConversationActivity && coverage.incompleteInsights && <p className="weekly-note">Conversation coverage was limited. Insights that span months or use partial inputs are excluded from qualitative sections.</p>}
      <p className="weekly-note">Scores come from your check-ins. Qualitative reflections use AI and may miss context. This report supports personal reflection. For a medical assessment, speak with a qualified professional.</p>
    </details>
    <WeeklyFeedback api={api} report={report} relevantLabel="Felt relevant to my month" />
  </>
}
