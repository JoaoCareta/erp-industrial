import React, { useEffect, useId, useRef, useState } from "react";
import type { RequestApi } from "../Workspace";
import { useRead } from "../useRead";

export type PhotoChange = { dataUrl: string | null };

/** An untouched field omits the photo from the save, including while the stored image is loading. */
export function ItemPhotoField({ api, path, change, onChange }: {
  api: RequestApi; path: string | null; change?: PhotoChange;
  onChange: (photo?: PhotoChange) => void;
}) {
  const saved = useRead<PhotoChange>(api, path);
  const help = useId();
  const upload = useRef<HTMLInputElement>(null);
  const activeRead = useRef<FileReader | null>(null);
  const [error, setError] = useState("");
  useEffect(() => () => { activeRead.current?.abort(); }, []);
  const url = change ? change.dataUrl : saved.value && saved.value !== "error" ? saved.value.dataUrl : null;
  function report(message: string) {
    upload.current?.setCustomValidity(message);
    setError(message);
  }

  return <div className="item-photo-field">
    <label>Foto do item
      <input ref={upload} type="file" accept="image/png,image/jpeg" aria-describedby={help} onChange={event => {
        const input = event.currentTarget;
        const selected = input.files?.[0];
        if (!selected) return;
        activeRead.current?.abort();
        onChange(undefined);
        const message = !["image/png","image/jpeg"].includes(selected.type) ? "Escolha uma foto PNG ou JPEG."
          : selected.size > 512 * 1024 ? "A foto deve ter até 512 KiB." : "";
        report(message);
        input.value = "";
        if (message) return;
        input.setCustomValidity("Aguarde a leitura da foto.");
        const reader = new FileReader();
        activeRead.current = reader;
        reader.onload = () => {
          report("");
          onChange({dataUrl:String(reader.result)});
        };
        reader.onerror = () => report("Não foi possível ler o arquivo da foto.");
        reader.readAsDataURL(selected);
      }}/>
    </label>
    <small id={help}>Opcional. PNG ou JPEG, até 512 KiB e 16 megapixels.</small>
    {error && <p role="alert">{error}{" "}
      <button type="button" onClick={() => report("")}>Descartar arquivo</button></p>}
    {!change && saved.value === "error" && <p role="alert">Não foi possível consultar a foto.{" "}
      <button type="button" onClick={saved.reload}>Tentar novamente</button></p>}
    {url && <img alt="Foto do item" src={url}/>}
    {url && <button type="button" onClick={() => {
      activeRead.current?.abort();
      report("");
      onChange({dataUrl:null});
    }}>Remover foto</button>}
  </div>;
}
