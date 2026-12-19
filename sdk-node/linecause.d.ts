export interface InitOptions {
  /** https://your-linecause-host (or LINECAUSE_ENDPOINT). http is allowed only for localhost. */
  endpoint?: string;
  /** An ingest key (or LINECAUSE_INGEST_KEY). */
  ingestKey?: string;
  /** Name of this service, e.g. payment-service (or LINECAUSE_SERVICE). */
  service?: string;
  environment?: string;
  /** Deployed commit. Detected from GIT_COMMIT, RENDER_GIT_COMMIT, VERCEL_GIT_COMMIT_SHA, GITHUB_SHA ... when omitted. */
  commitSha?: string;
  /** Project root used to report project-relative file paths. Defaults to process.cwd(). */
  appRoot?: string;
  /** Report uncaught exceptions without changing Node's crash behaviour. Default true. */
  captureUncaught?: boolean;
  /** Also report unhandled promise rejections (Node still crashes as usual). Default false. */
  captureRejections?: boolean;
}

export interface Context { method?: string; path?: string }

export function init(options?: InitOptions): void;
export function captureException(err: unknown, context?: Context): void;
export function flush(timeoutMs?: number): Promise<unknown>;
export function expressErrorHandler(): (err: unknown, req: any, res: any, next: (e?: unknown) => void) => void;
export function fastifyHook(): (request: any, reply: any, error: unknown, done: () => void) => void;
export function koaMiddleware(): (ctx: any, next: () => Promise<unknown>) => Promise<void>;
export function wrap<T extends (...args: any[]) => any>(fn: T): (...args: Parameters<T>) => Promise<Awaited<ReturnType<T>>>;
export function nextOnRequestError(err: unknown, request?: { method?: string; path?: string }): void;
export const version: string;
