import { useEffect, useRef, type ReactNode } from 'react';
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
  error,
  choose,
  start,
  control,
  onClose
}: {
  job: ImportStatus | undefined;
  busy: boolean;
  profileName: string;
  error: string;
  choose: () => void;
  start: (token: string) => void;
  control: (op: 'pause' | 'cancel') => void;
  onClose: () => void;
}) {
  const stage = job?.stage;
  const ready = stage === 'ready' && job;
  const pausable = stage === 'running';
  const resumable = stage === 'paused' && job?.token;
  const processed = job ? job.added + job.skipped + job.failed : 0;
  const stageLabel = {
    ready: '待绑定资料',
    running: '正在导入',
    paused: '已暂停',
    cancelled: '已取消',
    done: '导入报告',
    failed: '导入未完成'
  };
  return (
    <Modal title={stage ? stageLabel[stage] : '导入会话记录'} onClose={onClose}>
      <div aria-busy={busy || pausable} className="cv-modal-content">
        {error && (
          <p className="cv-error" role="alert">
            {error}
          </p>
        )}
        {!job && (
          <>
            <p>选择从 ChatGPT 导出的 ZIP 或 JSON。可同时选择同一批次的多个分片。</p>
            <p className="cv-muted">
              一次最多选择 32 个文件，共 1 GiB。单个 JSON 上限 64 MiB，批次 JSON 上限 192 MiB，单个附件上限 32 MiB。
            </p>
          </>
        )}
        {job && <p className="cv-filename">{job.name}</p>}
        {ready && (
          <>
            <p className="cv-muted">
              {job.parts} 个分片 · {job.total} 个会话
            </p>
            <dl className="cv-import-stats">
              <div>
                <dt>导入账号</dt>
                <dd>{profileName}</dd>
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
        {job && !ready && (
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
        {job && job.errors.length > 0 && (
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
            {job ? '重新选择' : '选择本地文件'}
          </button>
        )}
        {ready ? (
          <button
            type="button"
            className="cv-primary"
            disabled={busy || !ready.token}
            onClick={() => start(ready.token)}
          >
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
