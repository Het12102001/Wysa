export default function PrivacyNotice({ version }) {
  return (
    <details className="privacy-notice">
      <summary>Read the prototype privacy notice{version ? ' · Version ' + version : ''}</summary>
      <div>
        <p>This prototype notice requires review before public onboarding.</p>
        <p>MindReflect AI stores your account details, preferences, consent choices, and sign-in session records.
          Conversations and manual mood entries are saved to your account. Mood scores and optional notes are used for your
          check-in history and mood statistics. Weekly and monthly reflections are available on request.</p>
        <p>If you allow AI processing and send a chat message, its text and a limited history from that conversation
          are sent to Groq, an external AI provider. Avoid sharing identifying details or credentials.
          When you explicitly request an insight with conversation analysis enabled, Groq receives a limited selection of your own
          messages from that conversation. When you request a weekly or monthly reflection with report generation enabled, Groq receives a
          limited selection of eligible conversation insights. Mood statistics are calculated in the application. Report and
          notification preferences control which features you want when the required consent is in place.</p>
        <p>Report reminders contain generic availability information. You can change their timing and turn them off in Settings.
          Optional email reminders use your verified address and a sign-in link to the reflection.</p>
        <p>Optional product measurement is off until you enable it in Settings. It uses a separate activity key and event timing
          for aggregate usage. Turning it off clears the linked activity and report measurement records.</p>
        <p>You can withdraw optional consent in Settings. Withdrawal stops future processing that relies on that choice
          and removes affected derived insights or reports. Your original conversations and mood entries remain available.</p>
        <p>Deleting your account removes associated records from the active database. Backup deletion timelines and
          external AI provider retention or deletion terms still need review. Withdrawal cannot recall content already sent
          to a provider.</p>
      </div>
    </details>
  )
}
