// A real code-source process, started from its Gradle build (globalSetup).
import { ChildProcess, spawn } from 'child_process';
import fs from 'fs';
import net from 'net';
import os from 'os';
import path from 'path';
// eslint-disable-next-line @typescript-eslint/no-var-requires
const { CODE_SOURCE_BIN } = require('./paths');

// Node's fetch, put on the global object by environment.js. The panel's
// `fetch` is something else (see backend.ts).
declare const nodeFetch: typeof fetch;

async function freePort(): Promise<number> {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.unref();
    server.on('error', reject);
    server.listen(0, () => {
      const { port } = server.address() as net.AddressInfo;
      server.close(() => resolve(port));
    });
  });
}

async function waitFor(
  check: () => Promise<boolean>,
  what: string,
  timeoutMs = 20000,
) {
  const deadline = Date.now() + timeoutMs;
  while (!(await check().catch(() => false))) {
    if (Date.now() > deadline) throw new Error(`Timed out waiting for ${what}`);
    await new Promise(r => setTimeout(r, 100));
  }
}

/** A repository of SQL functions, as FUNCTION_SOURCES_FILE lists one
 * (018, 020). */
export type FunctionSource = {
  url: string;
  link?: string;
  engine?: 'trino' | 'oracle';
  path?: string;
};

export class CodeSource {
  private process?: ChildProcess;
  private readonly dataDir = fs.mkdtempSync(
    path.join(os.tmpdir(), 'code-source-'),
  );
  // Holds the function sources file (018), outside DATA_DIR, which
  // code-source owns.
  private readonly configDir = fs.mkdtempSync(
    path.join(os.tmpdir(), 'code-source-config-'),
  );

  private constructor(
    private readonly repoUrl: string,
    private readonly port: number,
    private readonly functionSources: FunctionSource[],
  ) {}

  /** Starts code-source on `repoUrl`, reading SQL functions from
   * `functionSources` (none by default), and waits until it serves the
   * tree and the function catalogue. */
  static async start(
    repoUrl: string,
    { functionSources = [] }: { functionSources?: FunctionSource[] } = {},
  ): Promise<CodeSource> {
    const codeSource = new CodeSource(repoUrl, await freePort(), functionSources);
    await codeSource.start();
    return codeSource;
  }

  get url(): string {
    return `http://127.0.0.1:${this.port}`;
  }

  /** (Re)starts the process on the same port. */
  async start(): Promise<void> {
    const sourcesFile = path.join(this.configDir, 'function-sources.json');
    fs.writeFileSync(
      sourcesFile,
      JSON.stringify({ sources: this.functionSources }),
    );
    this.process = spawn(CODE_SOURCE_BIN, [], {
      env: {
        ...process.env,
        PORT: String(this.port),
        REPO_URL: this.repoUrl,
        DATA_DIR: this.dataDir,
        // Tests refresh explicitly.
        REFRESH_INTERVAL_SECONDS: '0',
        FUNCTION_SOURCES_FILE: sourcesFile,
      },
      stdio: 'ignore',
    });
    // The catalogue is ready last: after the tree and every function
    // source.
    await waitFor(
      async () => (await nodeFetch(`${this.url}/api/v1/functions`)).ok,
      'code-source to serve the tree and functions',
    );
  }

  async stop(): Promise<void> {
    const child = this.process;
    if (!child || child.exitCode !== null) return;
    await new Promise(resolve => {
      child.once('exit', resolve);
      child.kill();
    });
  }

  async refresh(): Promise<void> {
    const response = await nodeFetch(`${this.url}/refresh`, { method: 'POST' });
    if (!response.ok)
      throw new Error(`refresh failed: ${await response.text()}`);
  }

  async remove(): Promise<void> {
    await this.stop();
    fs.rmSync(this.dataDir, { recursive: true, force: true });
    fs.rmSync(this.configDir, { recursive: true, force: true });
  }
}
