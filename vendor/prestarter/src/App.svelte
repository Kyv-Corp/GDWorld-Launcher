<script lang="ts">
    import { invoke } from "@tauri-apps/api/core";
    import { getCurrentWindow } from "@tauri-apps/api/window";
    import { onMount } from "svelte";
    import "$lib/assets/css/global.scss";
    import { assets } from "$lib/assets";

    const window = getCurrentWindow();
    const ru = typeof navigator !== "undefined" && /^ru\b/i.test(navigator.language);
    const copy = ru ? {
        close: "Закрыть", minimize: "Свернуть", guide: "Открыть гайд", choose: "Выбрать Java", retry: "Проверить снова",
        checking: "Проверяем Java…", missing: "Установите Java 21 с JavaFX или укажите уже установленную Java.",
        invalid: "Выберите файл java.exe из папки bin установленной Java 21 с JavaFX.",
        failed: "Не удалось запустить Java. Проверьте установку или выберите другой файл.",
        guideError: "Не удалось открыть браузер. Адрес гайда: gd-network.ddns.net/java",
    } : {
        close: "Close", minimize: "Minimize", guide: "Open the guide", choose: "Choose Java", retry: "Check again",
        checking: "Checking Java…", missing: "Install Java 21 with JavaFX or choose an existing installation.",
        invalid: "Choose java.exe in the bin folder of an installed Java 21 with JavaFX.",
        failed: "Java could not start. Check the installation or choose another file.",
        guideError: "The browser could not open. Visit gd-network.ddns.net/java for the guide.",
    };
    type Status = "missing" | "invalid" | "failed" | "guideError";
    let status = $state<Status | null>(null);
    let busy = $state(false);

    async function launch(manual = false) {
        if (busy) return;
        busy = true;
        try {
            const result = await invoke<Status | "cancelled" | "started">("launch_java", { manual });
            if (result !== "cancelled" && result !== "started") status = result;
        } catch {
            status = "failed";
        } finally {
            busy = false;
        }
    }

    async function openGuide() {
        try {
            await invoke("open_guide");
        } catch {
            status = "guideError";
        }
    }

    onMount(() => { void launch(); });
</script>

<svelte:head>
    <title>GDWorld Launcher</title>
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
</svelte:head>

<div data-tauri-drag-region class="app">
    <div class="controls">
        <button aria-label={copy.minimize} onclick={() => window.minimize()}><img alt="" src={assets.minimize} /></button>
        <button aria-label={copy.close} onclick={() => invoke("close_app")}><img alt="" src={assets.close} /></button>
    </div>
    <main>
        <img class="logo" alt="" src={assets.logo} />
        <h1>GDWorld Launcher</h1>
        <p role="status">{busy || !status ? copy.checking : copy[status]}</p>
        {#if status}
            <div class="actions">
                <button onclick={openGuide}>{copy.guide}</button>
                <button onclick={() => launch(true)} disabled={busy}>{copy.choose}</button>
                <button onclick={() => launch()} disabled={busy}>{copy.retry}</button>
            </div>
        {/if}
    </main>
</div>

<style lang="scss">
    .app {
        border-radius: 8px;
        width: 100vw;
        height: 100vh;
        display: grid;
        place-items: center;
        overflow: hidden;
        background: #fff url("lib/assets/images/bg.svg") center / cover;
        color: $text-primary;
        font-family: "Open Sans", sans-serif;
    }
    .controls {
        position: fixed;
        right: 0.5rem;
        top: 0.5rem;
        display: flex;
        gap: 0.25rem;
    }
    .controls button { background: transparent; padding: 0.2rem 0.4rem; border: 0; }
    main { padding: 1.5rem; text-align: center; }
    h1 { font-size: 1.5rem; font-weight: 600; }
    p { margin: 0.8rem 0 1.2rem; line-height: 1.4; }
    .logo { display: block; width: 68px; height: 68px; margin: 0 auto 0.5rem; }
    .actions { display: flex; justify-content: center; flex-wrap: wrap; gap: 0.4rem; }
    .actions button { padding: 0.55rem 0.7rem; border: 1px solid #d5ab56; border-radius: 0.4rem; color: #fff; background: #302719; }
    button { cursor: pointer; }
    button:disabled { cursor: default; opacity: 0.5; }
</style>
