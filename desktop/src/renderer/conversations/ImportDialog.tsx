import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { ImportStatus } from '../../shared/conversations';
import { Icon } from '../icons';

export function Modal({ title, children, onClose }: { title: string; children: ReactNode; onClose: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    dialog.showModal();
    return () => dialog.close();
  }, []);
  return (
    <dialog
      className="cv-modal"
      ref={ref}
      aria-label={title}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
    >
      <div className="cv-modal-header">
        <h2>{title}</h2>
        <button type="button" className="cv-icon" aria-label="关闭弹窗" onClick={onClose}>
          <Icon name="close" />
        </button>
      </div>
      {children}
    </dialog>
  );
}

export function ImportDialog({
  job,
  busy,
  profileName,
  profileColor,
  guide,
  error,
  choose,
  start,
  control,
  onClose
}: {
  job: ImportStatus | undefined;
  busy: boolean;
  profileName: string;
  profileColor: string;
  guide: (op: 'export-help' | 'export-page') => void;
  error: string;
  choose: () => void;
  start: (token: string) => void;
  control: (op: 'pause' | 'cancel') => void;
  onClose: () => void;
}) {
  const [local, setLocal] = useState(false);
  const account = (
    <span className="cv-account">
      <span className="dot" style={{ background: profileColor }} />
      {profileName}
    </span>
  );
  if (!job)
    return (
      <Modal title="导入会话记录" onClose={onClose}>
        <div className="cv-export" aria-busy={busy}>
          <div className="cv-export-account">
            {account}
            <span className="cv-muted">请核对网页中的登录账号，再申请导出。</span>
          </div>
          <div className="cv-export-switch">
            <button type="button" aria-pressed={!local} disabled={busy} onClick={() => setLocal(false)}>
              如何导出
            </button>
            <button type="button" aria-pressed={local} disabled={busy} onClick={() => setLocal(true)}>
              已有导出包
            </button>
          </div>
          {local ? (
            <>
              <div className="cv-export-file">
                <Icon name="arrowUp" />
                <strong>选择官方导出包</strong>
                <span>ZIP 无需解压，也支持同一批次的多个 JSON 分片。</span>
              </div>
              <p className="cv-muted">
                一次最多选择 32 个文件，共 1 GiB。单个 JSON 上限 64 MiB，批次 JSON 上限 192 MiB，单个附件上限 32 MiB。
              </p>
              <p>仅在本机检查文件，确认后才会写入。</p>
            </>
          ) : (
            <>
              <ol className="cv-export-steps">
                <li>
                  <strong>在 ChatGPT 申请导出</strong>
                  <p>点击头像 → 设置 → 数据控制 → 导出数据，再确认导出。</p>
                </li>
                <li>
                  <strong>收到邮件或短信后下载 ZIP</strong>
                  <p>最长可能需要 7 天。请在收到通知后 24 小时内下载，链接过期可重新申请。</p>
                </li>
                <li>
                  <strong>回到会话库，选择「已有导出包」</strong>
                  <p>直接选择 ZIP，无需解压。核对账号和工作区后确认导入。</p>
                </li>
              </ol>
              <div className="cv-export-help">
                找不到导出选项？
                <button type="button" disabled={busy} onClick={() => guide('export-help')}>
                  查看官方说明 <Icon name="external" />
                </button>
              </div>
            </>
          )}
          {error && (
            <p className="cv-error" role="alert">
              {error}
            </p>
          )}
          <div className="cv-export-actions">
            <button type="button" className={local ? 'cv-primary' : 'cv-control'} disabled={busy} onClick={choose}>
              {busy ? '处理中…' : '选择本地文件'}
            </button>
            {!local && (
              <button type="button" className="cv-primary" disabled={busy} onClick={() => guide('export-page')}>
                前往 ChatGPT <span aria-hidden="true">→</span>
              </button>
            )}
          </div>
        </div>
      </Modal>
    );
  const stage = job.stage;
  const ready = stage === 'ready';
  const pausable = stage === 'running';
  const resumable = stage === 'paused' && job?.token;
  const processed = job.added + job.skipped + job.failed;
  const stageLabel = {
    ready: '核对导入范围',
    running: '正在导入',
    paused: '已暂停',
    cancelled: '已取消',
    done: '导入报告',
    failed: '导入未完成'
  };
  return (
    <Modal title={stageLabel[stage]} onClose={onClose}>
      <div aria-busy={busy || pausable} className="cv-modal-content">
        {error && (
          <p className="cv-error" role="alert">
            {error}
          </p>
        )}
        <p className="cv-filename">{job.name}</p>
        {ready && (
          <>
            <p className="cv-muted">
              {job.parts} 个分片 · {job.total} 个会话
            </p>
            <dl className="cv-import-stats">
              <div>
                <dt>导入账号</dt>
                <dd>{account}</dd>
              </div>
              <div>
                <dt>工作区</dt>
                <dd>
                  {job.workspaces.length
                    ? job.workspaces
                        .map((workspace) => (workspace === 'unknown' ? '工作区未标明' : workspace))
                        .join('、')
                    : '工作区未标明'}
                </dd>
              </div>
              <div>
                <dt>来源</dt>
                <dd>官方导出包</dd>
              </div>
            </dl>
            <p className="cv-muted">确认文件属于此账号后再导入。记录仅保存在本机。</p>
          </>
        )}
        {!ready && (
          <>
            <p role="status">
              {job.total > 0 ? '已处理 ' + processed + ' / ' + job.total : '已处理 ' + processed + ' 条会话'}
            </p>
            {(job.total > 0 || pausable) && (
              <progress
                className="cv-progress"
                aria-label="导入进度"
                value={job.total > 0 ? Math.min(processed, job.total) : undefined}
                max={job.total > 0 ? job.total : undefined}
              />
            )}
            <dl className="cv-import-stats">
              <div>
                <dt>已导入</dt>
                <dd>{job.added}</dd>
              </div>
              <div>
                <dt>已跳过</dt>
                <dd>{job.skipped}</dd>
              </div>
              <div>
                <dt>解析失败</dt>
                <dd>{job.failed}</dd>
              </div>
              <div>
                <dt>不可用的附件</dt>
                <dd>{job.missing}</dd>
              </div>
            </dl>
            {(stage === 'paused' || stage === 'failed') && !resumable && (
              <p>重新选择同一批源文件后可继续，已成功导入的记录将跳过。</p>
            )}
            {stage === 'cancelled' && <p>已写入的会话可继续阅读。</p>}
          </>
        )}
        {(ready || pausable || stage === 'paused') && (
          <p className="cv-muted">关闭会话库或切换账号后，继续导入时可能需要重新选择原文件。</p>
        )}
        {job.errors.length > 0 && (
          <details className="cv-recovery">
            <summary>查看问题明细</summary>
            <ul>
              {job.errors.map((error, index) => (
                <li key={index}>{error}</li>
              ))}
            </ul>
          </details>
        )}
      </div>
      <div className="cv-modal-actions">
        {pausable || resumable ? (
          <button type="button" className="cv-control" disabled={busy} onClick={() => control('cancel')}>
            取消导入
          </button>
        ) : (
          <button type="button" className="cv-control" disabled={busy} onClick={choose}>
            {busy ? '检查中…' : '重新选择'}
          </button>
        )}
        {ready ? (
          <button type="button" className="cv-primary" disabled={busy || !job.token} onClick={() => start(job.token)}>
            确认导入
          </button>
        ) : resumable ? (
          <button type="button" className="cv-primary" disabled={busy} onClick={() => start(resumable)}>
            继续导入
          </button>
        ) : pausable ? (
          <button type="button" className="cv-primary" disabled={busy} onClick={() => control('pause')}>
            暂停
          </button>
        ) : (
          <button type="button" className="cv-control" onClick={onClose}>
            进入会话库
          </button>
        )}
      </div>
    </Modal>
  );
}
