export const optionalConsents = [
  {
    type: 'AI_PROCESSING',
    title: 'AI processing',
    description: 'Allow Groq to process messages you send and a limited history from the same conversation.',
    disabled: 'AI chat, conversation analysis, and AI reports stay unavailable.',
  },
  {
    type: 'CONVERSATION_ANALYSIS',
    title: 'Conversation analysis',
    description: 'Allow AI to turn your conversations into reflection insights when AI processing is enabled.',
    disabled: 'Conversation insights and AI reports stay unavailable.',
  },
  {
    type: 'REPORT_GENERATION',
    title: 'Report generation',
    description: 'Allow AI-generated reflection reports when AI processing and conversation analysis are enabled.',
    disabled: 'AI-generated reports stay unavailable.',
  },
]
