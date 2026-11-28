import type { Config } from "tailwindcss";

const config: Config = {
  content: [
    "./src/pages/**/*.{js,ts,jsx,tsx,mdx}",
    "./src/components/**/*.{js,ts,jsx,tsx,mdx}",
    "./src/app/**/*.{js,ts,jsx,tsx,mdx}",
  ],
  theme: {
    extend: {
      colors: {
        background: "var(--background)",
        foreground: "var(--foreground)",
        crypto: {
          green: "#0ecb81",
          red: "#f6465d",
          accent: "#f0b90b",
          dark: "#0b0e11",
          card: "#181a20",
          "card-hover": "#1e2329",
          border: "#2b313a",
          muted: "#848e9c",
        },
      },
    },
  },
  plugins: [],
};
export default config;
