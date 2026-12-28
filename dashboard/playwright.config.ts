import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "./tests",
  outputDir: "../target/browser-tests",
  workers: 1,
  timeout: 60000,
  use: {
    baseURL:
      process.env.DASHBOARD_PUBLIC_DEMO === "true"
        ? "http://127.0.0.1:5181"
        : process.env.DASHBOARD_CONTAINER === "true"
          ? "http://127.0.0.1:5180"
          : "http://127.0.0.1:5173",
    channel: "chrome",
    screenshot: "only-on-failure",
  },
});
