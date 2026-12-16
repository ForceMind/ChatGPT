import { useEffect, useState, useRef } from 'react';
import { createPortal } from 'react-dom';
import type { AssetItem, AssetAction } from '../shared/workbench';
import { SHELL_HEIGHT } from '../shared/model';
import { percent, transferText, running } from './download-state';
import './downloads.css';

type Props = {
  profile: string;
  open: boolean;
  toggle: () => void;
  close: () => void;
  manage: () => void;
  notice: (text: string) => void;
};
export function DownloadMenu({ profile, open, toggle, close, manage, notice }: Props) {
  const [rows, setRows] = useState<AssetItem[]>([]);
  const [error, setError] = useState(false);
  const button = useRef<HTMLButtonElement>(null);
  const api = window.profiles.workbench;
  useEffect(() => {
    let serial = 0;
    const refresh = async (id: string) => {
      if (id !== profile) return;
      const ticket = ++serial;
      try {
        const list = await api.recentDownloads(id);
        if (ticket === serial) {
          setRows(list);
          setError(false);
        }
      } catch {
        if (ticket === serial) setError(true);
      }
    };
    const stop = api.subscribe(refresh);
    const stopTicks = api.onTransfer((a) => {
      if (a.profileId === profile) setRows((old) => old.map((v) => (v.id === a.id ? a : v)));
    });
    void refresh(profile);
    return () => {
      serial++;
      stop();
      stopTicks();
    };
  }, [api, profile]);
  const jobs = rows.filter(running);
  const total = jobs.reduce((v, a) => v + a.totalBytes, 0);
  const progress =
    total && jobs.every((a) => a.totalBytes)
      ? Math.min(1, jobs.reduce((v, a) => v + a.receivedBytes, 0) / total)
      : undefined;
  const act = async (action: AssetAction) => {
    if (action.type === 'cancel' && !window.confirm('取消这项下载？已完成的文件将保留。')) return;
    try {
      await api.act(profile, action);
    } catch (e) {
      notice(e instanceof Error ? e.message : '下载操作失败');
    }
  };
  return (
    <>
      <button
        ref={button}
        className="dl-trigger"
        aria-label="下载"
        title={jobs.length ? `${jobs.length} 项下载` : '下载'}
        aria-expanded={open}
        onClick={toggle}
      >
        <svg
          width="28"
          height="28"
          viewBox="0 0 28 28"
          stroke="currentColor"
          strokeWidth="1.6"
          fill="none"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          {jobs.length > 0 && (
            <>
              <circle cx="14" cy="14" r="12" stroke="#ddd" />
              <circle
                cx="14"
                cy="14"
                r="12"
                transform="rotate(-90 14 14)"
                pathLength="100"
                strokeDasharray={`${Math.max(4, (progress ?? 0.25) * 100)} 100`}
                className={progress === undefined && jobs.some((a) => a.status === 'downloading') ? 'dl-unbounded' : ''}
              />
            </>
          )}
          <path d="M14 7v10m-4-4 4 4 4-4M8 20h12" />
        </svg>
        {jobs.length > 1 && <small>{jobs.length}</small>}
      </button>
      {open &&
        createPortal(
          <div
            className="dl-backdrop"
            style={{ top: SHELL_HEIGHT }}
            onClick={(e) => {
              if (e.target === e.currentTarget) close();
            }}
          >
            <section
              className="dl-flyout"
              style={{
                right: Math.max(12, window.innerWidth - (button.current?.getBoundingClientRect().right ?? 0) - 130)
              }}
              role="dialog"
              aria-label="最近下载"
            >
              <header>
                <strong>下载</strong>
                <span>{jobs.length ? jobs.length + ' 项未完成' : '最近下载'}</span>
                <button autoFocus aria-label="关闭下载浮窗" onClick={close}>
                  ×
                </button>
              </header>
              {error ? (
                <p>暂时无法读取下载记录</p>
              ) : !rows.length ? (
                <p>暂无下载</p>
              ) : (
                rows.map((a) => (
                  <div className="dl-entry" key={a.id}>
                    {a.thumbnailURL ? (
                      <img src={a.thumbnailURL} alt="" />
                    ) : (
                      <b>{a.fileName.split('.').pop()?.slice(0, 5).toUpperCase()}</b>
                    )}
                    <div>
                      <strong title={a.name}>
                        {a.status === 'downloading' && percent(a) !== undefined && (
                          <span style={{ float: 'right', paddingLeft: 6 }}>{percent(a)}%</span>
                        )}
                        {a.name}
                      </strong>
                      {a.status === 'downloading' && (
                        <progress max={100} value={percent(a)} aria-label={a.name + ' 下载进度'} />
                      )}
                      <span>{transferText(a)}</span>
                    </div>
                    {a.status === 'downloading' && (
                      <button aria-label="暂停下载" onClick={() => void act({ type: 'pause', id: a.id })}>
                        Ⅱ
                      </button>
                    )}
                    {a.status !== 'downloading' && a.resumable && (
                      <button aria-label="继续下载" onClick={() => void act({ type: 'resume', id: a.id })}>
                        ▷
                      </button>
                    )}
                    {a.active && (
                      <button aria-label="取消下载" onClick={() => void act({ type: 'cancel', id: a.id })}>
                        ×
                      </button>
                    )}
                    {a.status === 'ready' ? (
                      <button aria-label="在文件夹中显示" onClick={() => void act({ type: 'reveal', id: a.id })}>
                        <svg
                          width="20"
                          height="20"
                          viewBox="0 0 24 24"
                          fill="none"
                          stroke="currentColor"
                          strokeWidth="1.6"
                        >
                          <path d="M2 6q0-2 2-2h6l3 3h7q2 0 2 2v9q0 2-2 2H4q-2 0-2-2Z" />
                        </svg>
                      </button>
                    ) : (
                      !running(a) && <button onClick={manage}>查看</button>
                    )}
                  </div>
                ))
              )}
              <button className="dl-manage" onClick={manage}>
                查看全部下载 →
              </button>
            </section>
          </div>,
          document.body
        )}
    </>
  );
}
