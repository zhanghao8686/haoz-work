import type { QuestionInfo } from "@opencode-ai/sdk/v2/client";
import type { ConversationReference } from "@openwork/types/conversation-references";
import type { MemberSession, MemberSessionListResponse } from "@openwork/types/den/remote-sessions";
import { createContext, type ComponentType, type ReactNode } from "react";

export type ComposerQuestion = {
  questions: QuestionInfo[];
  busy: boolean;
  requestId: string;
  onReply: (answers: string[][]) => unknown;
  onDismiss?: () => void;
  collapsible?: boolean;
  shortcutActive?: boolean;
};

export type TextComposerConversationMentions = {
  enabled: boolean;
  sessions: readonly MemberSession[];
  data: MemberSessionListResponse | undefined;
  loading: boolean;
  error: boolean;
  onOpenChange?: (open: boolean) => void;
  onRetry: () => void;
  references: readonly ConversationReference[];
  onAddReference: (reference: ConversationReference) => void;
  onRemoveReference: (key: string) => void;
};

export type TextComposerProps = {
  label: string;
  draft: string;
  /** 已校验的企业表单本身可作为问题，补充说明可以留空。 */
  hasStructuredInput?: boolean;
  onDraftChange: (draft: string) => void;
  onSend: () => void | Promise<void>;
  disabled: boolean;
  sending: boolean;
  question?: ComposerQuestion;
  topAccessory?: ReactNode;
  status?: string;
  sendLabel: string;
  onStop?: () => void | Promise<void>;
  conversationMentions?: TextComposerConversationMentions;
};

export const TextComposerSlot = createContext<ComponentType<TextComposerProps> | null>(null);
