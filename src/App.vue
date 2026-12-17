<script setup lang="ts">
import { IonApp, IonRouterOutlet } from "@ionic/vue";
import { onBeforeMount, onMounted, onUnmounted } from "vue";
import MiniPlayer from "@/components/core/MiniPlayer.vue";
import SpotifySyncCard from "@/components/core/SpotifySyncCard.vue";
import UpdateChecker from "@/components/core/UpdateChecker.vue";
import { useLayout } from "@/composables/useLayout";
import useFavoritesStore from "@/stores/FavoritesStore";
import usePlayerStore from "@/stores/PlayerStore";
import { platform } from "@tauri-apps/plugin-os";
import useAudioService from "./services/AudioService";

const layout = useLayout();
const favorites_store = useFavoritesStore();
const player_store = usePlayerStore();
const audio_service = useAudioService();

let onAppStateChange: ((e: Event) => void) | null = null;

onBeforeMount(async () => {
  layout.applyStoredTheme();

  if (platform() == "android") {
    onAppStateChange = async (e: Event) => {
      const isActive = (e as CustomEvent<{ isActive: boolean }>).detail
        .isActive;
      if (isActive) {
        try {
          const status = await player_store.getNativeStatus();

          if (player_store.current_audio?.id != status.item.id) {
            let current = await audio_service.get(status.item.id);
            
            if (current == null)
              current = await audio_service.create(status.item);
            else
              current = await audio_service.update(
                await audio_service.build(status.item),
              );
            
              player_store.setCurrent(current);
          }

          if (status.playing) player_store.startProgressTimer();
          else player_store.stopProgressTimer();

          player_store.setRepeat(status.repeating);
        } catch (ignored) {}
      } else player_store.stopProgressTimer();
    };

    window.addEventListener("appStateChange", onAppStateChange);
  }
});

onMounted(() => {
  if (platform() == "android") window.SplashBridge?.hide();

  favorites_store.init();
  player_store.initListeners();
});

onUnmounted(() => {
  if (onAppStateChange)
    window.removeEventListener("appStateChange", onAppStateChange);
});
</script>

<template>
  <ion-app>
    <ion-router-outlet />
    <MiniPlayer />
    <SpotifySyncCard />
    <UpdateChecker />
  </ion-app>
</template>
