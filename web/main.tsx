import { useEffect, useRef, useState, type FormEvent } from "react";
import { createRoot } from "react-dom/client";
import {
  Layers,
  Plus,
  X,
  Cpu,
  Timer,
  Zap,
  CircleCheck,
  Archive,
  RotateCcw,
  CalendarClock,
  Inbox,
  Copy,
} from "lucide-react";
import "./style.css";

type Job = {
  id: string;
  state: string;
  kind: string;
  attempts: number;
  max_attempts: number;
  priority: number;
  owner?: string;
  result?: string;
  error?: string;
  created_at: string;
  due: string;
};
type Overview = {
  showcase: boolean;
  counts: { state: string; total: number }[];
  workers: { name: string }[];
  jobs: Job[];
  schedules: { id: string; cron: string; due: string; spec: string }[];
};
const stages = [
  ["WAITING", "Waiting", Timer],
  ["RUNNING", "Running", Zap],
  ["SUCCEEDED", "Succeeded", CircleCheck],
  ["DEAD", "Dead letters", Archive],
] as const;
const kinds: Record<string, string> = {
  WORD_COUNT: "Count words",
  UPPERCASE: "Convert to uppercase",
  WAIT: "Wait 10 seconds",
  FLAKY: "Fail once, then succeed",
  FAIL: "Always fail",
};

async function request(
  path: string,
  method = "GET",
  body?: unknown,
  key?: string,
) {
  const response = await fetch("/api/" + path, {
    method,
    body: JSON.stringify(body),
    headers: {
      "Content-Type": "application/json",
      ...(key ? { "Idempotency-Key": key } : {}),
    },
  });
  if (!response.ok)
    throw Error(
      response.status === 429
        ? "This shared queue is busy. Try again in a minute."
        : response.status === 400
          ? "Check your input and cron expression."
          : response.status === 409
            ? "That job changed. Refresh and try again."
            : "Service unavailable.",
    );
  return response;
}

function SchedulePreview() {
  const [cron, setCron] = useState("0 */5 * * * *");
  const [runs, setRuns] = useState<string[]>([]);
  const [previewing, setPreviewing] = useState(false);
  const [error, setError] = useState("");

  async function preview() {
    setRuns([]);
    setError("");
    setPreviewing(true);
    try {
      const query = new URLSearchParams({ cron });
      const response = await request(`schedules/preview?${query}`);
      const result: { runs: string[] } = await response.json();
      setRuns(result.runs);
    } catch (e) {
      setError(e instanceof Error ? e.message : "Preview failed");
    } finally {
      setPreviewing(false);
    }
  }

  return (
    <div className="schedule-preview">
      <label>
        Cron in UTC (seconds first)
        <input
          name="cron"
          required
          maxLength={100}
          readOnly={previewing}
          value={cron}
          onChange={(e) => {
            setCron(e.target.value);
            setRuns([]);
            setError("");
          }}
        />
      </label>
      <button type="button" disabled={!cron.trim() || previewing} onClick={preview}>
        {previewing ? "Checking…" : "Preview next runs"}
      </button>
      <div aria-live="polite">
        {error && <p>{error}</p>}
        {runs.length > 0 && (
          <>
            <b>Next five runs in UTC</b>
            <ol>
              {runs.map((run) => (
                <li key={run}><time dateTime={run}>{run}</time></li>
              ))}
            </ol>
          </>
        )}
      </div>
    </div>
  );
}

function Console() {
  const [data, setData] = useState<Overview>();
  const [filter, setFilter] = useState("ALL");
  const [offline, setOffline] = useState(false);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [repeat, setRepeat] = useState(false);
  const [revision, refresh] = useState(0);
  const [copiedJobId, setCopiedJobId] = useState<string | null>(null);
  const [copyErrorJobId, setCopyErrorJobId] = useState<string | null>(null);

  const modal = useRef<HTMLDialogElement>(null);
  const key = useRef("");
  useEffect(() => {
    let stopped = false;
    let timeout: number;
    async function poll() {
      try {
        const response = await request("overview?state=" + filter);
        const snapshot = await response.json();
        if (!stopped) {
          setData(snapshot);
          setOffline(false);
        }
      } catch {
        if (!stopped) setOffline(true);
      }
      if (!stopped) timeout = window.setTimeout(poll, 1500);
    }
    poll();
    return () => {
      stopped = true;
      clearTimeout(timeout);
    };
  }, [filter, revision]);

  async function act(action: () => Promise<unknown>) {
    setBusy(true);
    setError("");
    try {
      await action();
      refresh((n) => n + 1);
    } catch (e) {
      setError(e instanceof Error ? e.message : "Request failed");
    } finally {
      setBusy(false);
    }
  }
  async function copyJobId(id: string) {
    try {
      await navigator.clipboard.writeText(id);
      setCopiedJobId(id);
      setCopyErrorJobId(null);
    } catch {
      setCopyErrorJobId(id);
      setCopiedJobId(null);
    }
  }

  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const fields = new FormData(e.currentTarget);
    const task = {
      kind: fields.get("kind"),
      input: fields.get("input"),
      maxAttempts: Number(fields.get("attempts")),
      priority: Number(fields.get("priority")),
      delaySeconds: Number(fields.get("delay")),
    };
    act(async () => {
      if (repeat)
        await request("schedules", "POST", { cron: fields.get("cron"), task });
      else await request("jobs", "POST", task, key.current);
      setFilter("ALL");
      modal.current?.close();
    });
  }
  return (
    <>
      <header>
        <div>
          <b>
            <Layers /> QueueForge
          </b>
          <a href="/guide.html">Guide</a>
          <span className="live">
            {offline ? "Disconnected" : data ? "Live" : "Connecting"}
          </span>
        </div>
      </header>
      <main>
        <div className="row">
          <div>
            <small>OPERATIONS</small>
            <h1>Job queue</h1>
          </div>
          <button
            className="primary"
            disabled={!data}
            onClick={() => {
              setError("");
              key.current = crypto.randomUUID();
              modal.current?.showModal();
            }}
          >
            <Plus /> New job
          </button>
        </div>
        {data?.showcase && (
          <section className="sample">
            <b>Live shared queue</b>
            <p>
              Try a real Spring Boot job. It will fail once, retry and return
              its result on the second attempt. Everyone sees the same sample
              jobs. History resets after 30 minutes or a server restart.
            </p>
            <button
              className="primary"
              disabled={busy}
              onClick={() =>
                act(async () => {
                  await request(
                    "jobs",
                    "POST",
                    {
                      kind: "FLAKY",
                      input: "Hello from QueueForge",
                      maxAttempts: 2,
                      priority: 5,
                    },
                    crypto.randomUUID(),
                  );
                  setFilter("ALL");
                })
              }
            >
              Run sample job
            </button>
          </section>
        )}
        <div className="stats">
          {stages.map(([state, label, Icon]) => (
            <button
              key={state}
              aria-pressed={filter === state}
              onClick={() => setFilter(filter === state ? "ALL" : state)}
            >
              <span>
                <Icon className={state} /> {label}
              </span>
              <strong>
                {data
                  ? data.counts.find((c) => c.state === state)?.total ?? 0
                  : "Loading..."}
              </strong>
            </button>
          ))}
        </div>
        <div className="workers">
          <Cpu />
          {data ? (
            <>
              {data.workers.length} active{" "}
              {data.workers.length === 1 ? "worker" : "workers"}
              {data.workers.map((w) => (
                <code key={w.name}>{w.name.slice(0, 8)}</code>
              ))}
            </>
          ) : (
            "Loading workers..."
          )}
        </div>
        {offline && (
          <p role="alert">Connection lost. Retrying automatically.</p>
        )}
        {error && !modal.current?.open && <p role="alert">{error}</p>}
        {!!data?.schedules.length && (
          <section>
            <h2>Recurring jobs</h2>
            {data.schedules.map((s) => (
              <div className="schedule" key={s.id}>
                <CalendarClock />
                {kinds[JSON.parse(s.spec).kind]}
                <code>{s.cron} UTC</code> Next{" "}
                {new Date(s.due).toLocaleString()}
                <button
                  disabled={busy}
                  onClick={() =>
                    act(() => request("schedules/" + s.id, "DELETE"))
                  }
                >
                  Stop schedule
                </button>
              </div>
            ))}
          </section>
        )}
        <section>
          <div className="row">
            <h2>Recent jobs</h2>
            <select
              aria-label="Filter jobs"
              value={filter}
              onChange={(e) => setFilter(e.target.value)}
            >
              <option value="ALL">All states</option>
              {stages.map(([s, l]) => (
                <option key={s} value={s}>
                  {l}
                </option>
              ))}
            </select>
          </div>
          <div className="scroll">
            <table>
              <thead>
                <tr>
                  {[
                    "Job",
                    "Status",
                    "Priority",
                    "Attempts",
                    "Worker",
                    "Created",
                    "Result or error",
                  ].map((h) => (
                    <th key={h}>{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {data?.jobs.map((j) => (
                  <tr key={j.id}>
                    <td>
                      {kinds[j.kind]}
                      <div className="job-id">
                        <code title={j.id}>{j.id.slice(0, 8)}</code>
                        <button
                          type="button"
                          className="copy-id"
                          aria-label="Copy full job ID"
                          title="Copy full job ID"
                          onClick={() => copyJobId(j.id)}
                        >
                          <Copy />
                        </button>
                        {copiedJobId === j.id && (
                          <span role="status">Copied!</span>
                        )}
                        {copyErrorJobId === j.id && (
                          <span role="alert" className="copy-error">
                            Clipboard unavailable. Select and copy this ID manually:{" "}
                            <code>{j.id}</code>
                          </span>
                        )}
                      </div>
                    </td>
                    <td>
                      <span className={"badge " + j.state}>
                        {stages.find(([s]) => s === j.state)?.[1]}
                      </span>
                    </td>
                    <td>{j.priority}</td>
                    <td>
                      {j.attempts} / {j.max_attempts}
                    </td>
                    <td>
                      <code>{j.owner?.slice(0, 8) ?? "—"}</code>
                    </td>
                    <td>{new Date(j.created_at).toLocaleTimeString()}</td>
                    <td>
                      {j.error ??
                        j.result ??
                        (j.state === "WAITING"
                          ? "Due " + new Date(j.due).toLocaleTimeString()
                          : "—")}
                      {j.state === "DEAD" && (
                        <button
                          disabled={busy}
                          onClick={() =>
                            act(() =>
                              request("jobs/" + j.id + "/retry", "POST"),
                            )
                          }
                        >
                          <RotateCcw /> Retry
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {!data?.jobs.length && (
            <div className="empty">
              <Inbox />
              <h3>
                {!data
                  ? "Connecting to the queue"
                  : filter === "ALL"
                    ? "Your queue is empty"
                    : "No jobs in this state"}
              </h3>
              {filter === "ALL"
                ? "Create a job to see its attempts and result here."
                : "Choose another filter to see more jobs."}
            </div>
          )}
        </section>
      </main>
      <dialog
        ref={modal}
        onClose={() => setError("")}
        aria-labelledby="jobtitle"
      >
        <form
          onSubmit={submit}
          onChange={() => (key.current = crypto.randomUUID())}
        >
          <div className="row">
            <h2 id="jobtitle">New job</h2>
            <button
              type="button"
              aria-label="Close"
              onClick={() => modal.current?.close()}
            >
              <X />
            </button>
          </div>
          <label>
            Task
            <select name="kind">
              {Object.entries(kinds).map(([k, l]) => (
                <option key={k} value={k}>
                  {l}
                </option>
              ))}
            </select>
          </label>
          <label>
            Input
            <textarea
              name="input"
              readOnly={data?.showcase}
              required
              maxLength={4096}
              defaultValue="Hello from QueueForge"
            />
          </label>
          <div className="pair">
            <label>
              Priority (9 is highest)
              <input
                name="priority"
                type="number"
                min={0}
                max={9}
                required
                defaultValue={5}
              />
            </label>
            <label>
              Max attempts
              <input
                name="attempts"
                type="number"
                required
                min={1}
                max={data?.showcase ? 3 : 8}
                defaultValue={3}
              />
            </label>
          </div>
          {!data?.showcase && (
            <label className="check">
              <input
                type="checkbox"
                checked={repeat}
                onChange={(e) => setRepeat(e.target.checked)}
              />{" "}
              Repeat on a schedule
            </label>
          )}
          {repeat ? (
            <SchedulePreview />
          ) : (
            <label>
              Delay in seconds
              <input
                name="delay"
                type="number"
                min={0}
                max={data?.showcase ? 30 : 86400}
                required
                defaultValue={0}
              />
            </label>
          )}
          {error && <p role="alert">{error}</p>}
          <button className="primary" disabled={busy}>
            {repeat ? "Create schedule" : "Queue job"}
          </button>
        </form>
      </dialog>
    </>
  );
}
createRoot(document.getElementById("root")!).render(<Console />);
