export default function PrivacyNotice({ version }) {
  return (
    <details className="privacy-notice">
      <summary>Read the prototype privacy notice{version ? ' · Version ' + version : ''}</summary>
      <div>
        <p>This prototype notice requires review before public onboarding.</p>
        <p>MindReflect AI stores your account details, preferences, consent choices, and sign-in session records.
          Future features will let you save conversations and mood entries and receive optional reflection reports.</p>
        <p>If you allow AI processing, a future feature may send relevant content to an external AI provider.
          Conversation analysis and report generation are separate choices. Report and notification preferences control
          which features you want when the required consent is in place.</p>
        <p>You can withdraw optional consent in Settings. Withdrawal stops future processing that relies on that choice
          and removes affected derived insights or reports. Your original conversations and mood entries remain available.</p>
        <p>Deleting your account removes associated records from the active database. Backup deletion timelines and
          external AI provider retention or deletion terms still need review. Withdrawal cannot recall content already sent
          to a provider.</p>
      </div>
    </details>
  )
}
