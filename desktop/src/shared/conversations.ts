export type LibraryFile = {
  id: string;
  name: string;
  mime: string;
  size: number;
  state: 'available' | 'missing' | 'reference-only' | 'failed';
};
export type LibraryNode = {
  id: string;
  parent: string | null;
  role: string;
  text: string;
  time: number | null;
  files: LibraryFile[];
};
export type Conversation = {
  batch?: string;
  id: string;
  remoteId: string | null;
  title: string;
  workspace: string;
  updated: number | null;
  observed: number;
  nodes: LibraryNode[];
  current: string;
  leaves: string[];
  issues: string[];
  tags: string[];
};
export type LibraryItem = Pick<Conversation, 'id' | 'title' | 'workspace' | 'updated' | 'observed' | 'tags'> & {
  snippet: string;
  match?: string;
  branch?: number;
};
export type LibraryQuery = {
  text: string;
  workspace: string;
  role?: string;
  date?: string;
  tag?: string;
  files?: boolean;
  offset?: number;
};
export type ImportStatus = {
  stage: 'ready' | 'running' | 'paused' | 'cancelled' | 'done' | 'failed';
  total: number;
  added: number;
  skipped: number;
  failed: number;
  missing: number;
  bytes: number;
  parts: number;
  errors: string[];
  workspaces: string[];
  token: string;
  name: string;
};
export type LibraryRequest =
  | { op: 'list'; query: LibraryQuery }
  | { op: 'read' | 'open' | 'report'; id: string; workspace: string }
  | { op: 'tags'; id: string; workspace: string; tags: string[] }
  | { op: 'preview'; id: string; workspace: string; file: string }
  | { op: 'export-page' | 'export-help' | 'choose' | 'status' | 'pause' | 'cancel' }
  | { op: 'import'; token: string; confirmed: boolean };
export type LibraryResult = {
  items?: LibraryItem[];
  total?: number;
  workspaces?: string[];
  tags?: string[];
  conversation?: Conversation;
  job?: ImportStatus;
  preview?: { text?: string; image?: string };
  error?: string;
};
export type LibraryCall = (profileId: string, request: LibraryRequest) => Promise<LibraryResult>;
