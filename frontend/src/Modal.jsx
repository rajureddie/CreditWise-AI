import React, { useEffect, useRef } from 'react';
import { X } from 'lucide-react';

export default function Modal({ title, description, close, busy, children, wide }) {
  const dialog = useRef(null);

  useEffect(() => {
    const element = dialog.current;
    element.showModal();
    return () => element.close();
  }, []);

  return (
    <dialog
      className={wide ? 'modal modal-wide' : 'modal'}
      aria-labelledby="dialog-title"
      aria-describedby="dialog-description"
      ref={dialog}
      onCancel={(event) => {
        event.preventDefault();
        if (!busy) close();
      }}
    >
      <header className="modal-header">
        <div>
          <h2 id="dialog-title">{title}</h2>
          <p id="dialog-description">{description}</p>
        </div>
        <button className="icon-button" type="button" aria-label="Close dialog" onClick={close} disabled={busy}>
          <X size={20} />
        </button>
      </header>
      {children}
    </dialog>
  );
}
