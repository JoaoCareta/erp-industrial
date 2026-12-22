import { defineConfig } from "vite";

/** O estilo sai num arquivo só, na ordem dos pacotes: por módulo, a ordem dele dependeria da primeira tela aberta. */
export default defineConfig({ build: { cssCodeSplit: false } });
