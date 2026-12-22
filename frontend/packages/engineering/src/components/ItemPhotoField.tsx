import React, { useEffect, useId, useRef, useState } from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import type { PhotoChange } from "../domain/catalog";
import { RemoveButton } from "./RemoveButton";

import "../photo.css";

/** 512 KiB, o teto da foto no back. */
const PHOTO_MAX_BYTES = 524_288;

const photoTypes = new Set(["image/png", "image/jpeg"]);

function photoError(file: File): string {
  if (!photoTypes.has(file.type)) return "Escolha uma foto PNG ou JPEG.";
  return file.size > PHOTO_MAX_BYTES ? "A foto deve ter até 500 KB." : "";
}

type Props = { path: string | null; change?: PhotoChange; onChange: (photo?: PhotoChange) => void };

/** Um campo intocado omite a foto do salvamento, inclusive enquanto a imagem salva carrega. */
export function ItemPhotoField({ path, change, onChange }: Readonly<Props>) {
  const saved = useRead<PhotoChange>(useApi(), path);
  const help = useId();
  const upload = useRef<HTMLInputElement>(null);
  const activeRead = useRef<FileReader | null>(null);
  const [error, setError] = useState("");
  useEffect(
    () => () => {
      activeRead.current?.abort();
    },
    [],
  );
  const stored = saved.value && saved.value !== "error" ? saved.value.dataUrl : null;
  const url = change ? change.dataUrl : stored;
  function report(message: string) {
    upload.current?.setCustomValidity(message);
    setError(message);
  }
  function choose(input: HTMLInputElement) {
    const selected = input.files?.[0];
    if (!selected) return;
    activeRead.current?.abort();
    onChange(undefined);
    const message = photoError(selected);
    report(message);
    input.value = "";
    if (message) return;
    input.setCustomValidity("Aguarde a leitura da foto.");
    const reader = new FileReader();
    activeRead.current = reader;
    reader.onload = () => {
      report("");
      onChange({ dataUrl: typeof reader.result === "string" ? reader.result : "" });
    };
    reader.onerror = () => report("Não foi possível ler o arquivo da foto.");
    reader.readAsDataURL(selected);
  }

  return (
    <div className="item-photo-field">
      <label>
        Foto do item{" "}
        <input
          ref={upload}
          type="file"
          accept="image/png,image/jpeg"
          aria-describedby={help}
          onChange={(event) => choose(event.currentTarget)}
        />
      </label>
      <small id={help}>Opcional. PNG ou JPEG, até 500 KB.</small>
      {error && (
        <p role="alert">
          {error}{" "}
          <button type="button" onClick={() => report("")}>
            Descartar arquivo
          </button>
        </p>
      )}
      {!change && saved.value === "error" && (
        <p role="alert">
          Não foi possível consultar a foto.{" "}
          <button type="button" onClick={saved.reload}>
            Tentar novamente
          </button>
        </p>
      )}
      {url && <img alt="Foto do item" src={url} />}
      {url && (
        <RemoveButton
          label="Remover foto"
          title="Remover foto?"
          confirm="Remover"
          cancel="Manter foto"
          remove={() => {
            activeRead.current?.abort();
            report("");
            onChange({ dataUrl: null });
          }}
        >
          A foto sai do cadastro quando você salvar.
        </RemoveButton>
      )}
    </div>
  );
}
