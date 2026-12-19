import { formatDate, moodAt, moods } from '../mood/moodDisplay.js'
import { MoodTrendChart } from '../mood/MoodTrends.jsx'
import WeeklyFeedback from './WeeklyFeedback.jsx'

const categories = [
  ['THEME', 'What was on your mind'],
  ['EMOTION', 'Emotional reflections'],
  ['POSITIVE', 'Moments worth remembering'],
  ['CHALLENGE', 'Challenges you navigated'],
  ['COPING', 'Things you tried'],
  ['GOAL', 'Goals you mentioned'],
]

function countLabel(count, singular) {
  return count + ' ' + singular + (count === 1 ? '' : 's')
}

function EvidenceGroup({ title, kind, items }) {
  if (!items.length) return null
  return <section className="weekly-card">
    <h2>{title}</h2>
    {kind === 'EMOTION' && <p className="weekly-note">AI-inferred observations from eligible conversations.</p>}
    <ul className="weekly-rows">
      {items.map((item) => <li className="weekly-row" key={item.ref}>
        <span className={kind === 'EMOTION' ? 'capitalize' : undefined}>{item.text}</span>
        {kind === 'THEME' && <span className="weekly-note">{item.observations > 1 ? 'Recurring · ' : ''}
          {countLabel(item.observations, 'conversation')}
        </span>}
      </li>)}
    </ul>
  </section>
}

export default function WeeklyReportContents({ report, api, engage }) {
  const { statistics: data, reflection } = report
  const { mood, activity, coverage, comparison, evidence } = data
  const difference = comparison.averageDifference

  return <>
    <section className="weekly-card" aria-labelledby="weekly-glance">
      <h2 id="weekly-glance">Your week at a glance</h2>
      <dl className="weekly-metrics">
        <div><dt>Mood check-ins</dt><dd>{mood.recordedDays} of 7</dd></div>
        {mood.averageMood != null && <div><dt>Average recorded mood</dt><dd>{mood.averageMood.toFixed(1)} <small>/ 5</small></dd></div>}
        <div><dt>Active days</dt><dd>{activity.activeDays}</dd></div>
        {coverage.includesConversationActivity && <div><dt>Conversations</dt><dd>{activity.conversations}</dd></div>}
      </dl>
    </section>
    <section className="weekly-card" aria-labelledby="weekly-mood">
      <h2 id="weekly-mood">Mood journey</h2>
      {mood.recordedDays > 0 ? <MoodTrendChart data={mood.dailyTrend} /> : <p className="weekly-note">No mood check-ins were recorded this week.</p>}
      <details className="weekly-coverage">
        <summary>Daily check-ins</summary>
        <ol className="weekly-rows">
          {mood.dailyTrend.map(({ date, moodScore }) => <li key={date} className="weekly-row">
            <time dateTime={date}>{formatDate(date, { weekday: 'short', month: 'short', day: 'numeric' })}</time>
            <span>{moodAt(moodScore)?.label ?? 'No check-in'}</span>
          </li>)}
        </ol>
      </details>
      {mood.recordedDays > 0 && <ul className="weekly-distribution" aria-label="Mood distribution">
        {moods.map(({ key, label }) => <li key={key}>{label} <span>{mood.distribution[key]}</span></li>)}
      </ul>}
      <div className="weekly-state">
        <h3 className="font-semibold">Compared with the previous week</h3>
        <p className="weekly-note">{countLabel(comparison.previousMoodDays, 'mood check-in')} and {countLabel(comparison.previousActiveDays, 'active day')} last week.
          {coverage.includesConversationActivity && ' ' + countLabel(comparison.previousConversations, 'conversation') + ' last week.'}</p>
        {difference == null
          ? <p className="weekly-note">An average mood comparison needs at least {comparison.minimumMoodDays} recorded days in each week.</p>
          : <p className="weekly-note">The previous recorded average was {comparison.previousAverage.toFixed(1)} out of 5.
            {' '}{difference === 0 ? 'The average stayed the same.' : 'The average changed by ' + (difference > 0 ? '+' : '−')
              + Math.abs(difference).toFixed(1) + ' points on the five-point scale.'}</p>}
      </div>
    </section>
    {evidence.length > 0 && <div className="weekly-two">
      {categories.map(([kind, title]) => <EvidenceGroup key={kind} kind={kind} title={title} items={evidence.filter((item) => item.kind === kind)} />)}
    </div>}
    {reflection?.details.reflections.length > 0 && <section className="weekly-card">
      <h2>Looking back</h2>
      <ul className="weekly-rows">{reflection.details.reflections.map((text, index) => <li key={index}>{text}</li>)}</ul>
    </section>}
    {reflection?.details.suggestions.length > 0 && <section className="weekly-card">
      <h2>Small steps for next week</h2>
      <ul className="weekly-rows">{reflection.details.suggestions.map(({ title, description }, index) => (
        <li key={index}><h3 className="font-semibold">{title}</h3><p>{description}</p></li>
      ))}</ul>
    </section>}
    {reflection?.details.question && <section className="weekly-card">
      <h2>A question for you</h2><p className="weekly-question">{reflection.details.question}</p>
    </section>}
    <details className="weekly-card weekly-coverage" onToggle={(event) => { if (event.currentTarget.open) engage() }}>
      <summary>What informed this report</summary>
      <p className="weekly-note">This report used {countLabel(coverage.moodDays, 'recorded mood day')} and {countLabel(coverage.availableInsights, 'eligible conversation insight')}.
        {coverage.includesConversationActivity && ' ' + countLabel(coverage.conversationsWithoutInsights, 'conversation') + ' lacked an insight confined to this week.'}</p>
      {coverage.incompleteInsights && <p className="weekly-note">Conversation coverage was limited. Only observations attributable to this week are included.</p>}
      <p className="weekly-note">Mood values come from your check-ins. Qualitative observations are AI-generated and may miss context.
        This reflection is for personal wellness. For a medical assessment, speak with a qualified professional.</p>
    </details>
    <WeeklyFeedback api={api} report={report} />
  </>
}
