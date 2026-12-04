export type InitiatorView =
  | "SENDING"
  | "DONE"
  | "NEEDS_ACTION"
  | "FAILED"
  | "AWAITING_RESULT";

export type InternalState =
  | "ACCEPTED"
  | "IN_PROCESS"
  | "EXECUTED"
  | "DECLARED_BY_OPERATOR"
  | "ACTION_REQUIRED"
  | "PERMANENT_ERROR";

export type AttemptState = "SENDING" | "ACCEPTED" | "FAILED" | "UNKNOWN";

export type ErrorKind = "" | "TEMPORARY" | "PERMANENT" | "CONTENT_REJECTED" | "MALFORMED";

export interface JobView {
  id: string;
  title: string;
  view: InitiatorView;
  resultConfirmed: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface HistoryRow {
  at: string;
  text: string;
}

export interface AttemptShort {
  at: string;
  state: string;
}

export interface JobHistory {
  history: HistoryRow[];
  attempts: AttemptShort[];
}

export interface QueueRow {
  id: string;
  businessKey: string;
  title: string;
  internalState: InternalState;
  initiatorView: InitiatorView;
  updatedAt: string;
}

export interface OperatorAttempt {
  deliveryId: string;
  state: AttemptState;
  errorKind: ErrorKind;
  responseCode: number;
  attemptedAt: string;
}

export interface OperatorEvent {
  kind: string;
  actor: string;
  at: string;
}

export interface OperatorDeclaration {
  operator: string;
  reason: string;
  at: string;
}

export interface JobDetail {
  id: string;
  businessKey: string;
  title: string;
  internalState: InternalState;
  initiatorView: InitiatorView;
  resultConfirmed: boolean;
  attempts: OperatorAttempt[];
  events: OperatorEvent[];
  declarations: OperatorDeclaration[];
}

export interface DivergenceRow {
  jobId: string;
  at: string;
  details: string;
}

export interface DivergencesResponse {
  divergences: DivergenceRow[];
  count: number;
}

export interface ReconcileResponse {
  [key: string]: unknown;
}

export interface ReportRow {
  businessKey: string;
  title: string;
  confirmedBy: string;
  confirmedAt: string;
  acceptedSeqn: number;
  resultStatus: string;
  events: number;
}

export interface DeclaredRow {
  businessKey: string;
  title: string;
  note: string;
}

export interface ReportResponse {
  executed: ReportRow[];
  declaredNotConfirmed: DeclaredRow[];
}

export interface CreateJobRequest {
  businessKey?: string;
  title: string;
  payload?: Record<string, string>;
  confirmDuplicate?: boolean;
}

export interface ApiError {
  error: string;
  similarJobId?: string;
}

export class ApiFailure extends Error {
  status: number;
  body: ApiError | null;

  constructor(status: number, body: ApiError | null, message: string) {
    super(message);
    this.status = status;
    this.body = body;
  }
}
