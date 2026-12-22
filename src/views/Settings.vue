<script setup lang="ts">
import EsFlagIcon from "@iconify-vue/circle-flags/es";
import CaFlagIcon from "@iconify-vue/circle-flags/es-ct";
import GbFlagIcon from "@iconify-vue/circle-flags/gb";
import ZhFlagIcon from "@iconify-vue/circle-flags/lang-zh";
import ArFlagIcon from "@iconify-vue/circle-flags/lang-ar";
import ItFlagIcon from "@iconify-vue/circle-flags/it";
import FrFlagIcon from "@iconify-vue/circle-flags/fr";
import DeFlagIcon from "@iconify-vue/circle-flags/de";
import PtFlagIcon from "@iconify-vue/circle-flags/pt";
import RuFlagIcon from "@iconify-vue/circle-flags/ru";
import PlFlagIcon from "@iconify-vue/circle-flags/pl";
import NlFlagIcon from "@iconify-vue/circle-flags/nl";
import JaFlagIcon from "@iconify-vue/circle-flags/jp";
import SpotifyIcon from "@iconify-vue/logos/spotify-icon";

import { appLocalDataDir, join } from "@tauri-apps/api/path";
import { readDir, remove, exists } from "@tauri-apps/plugin-fs";
import type {
  IonSelectCustomEvent,
  IonToggleCustomEvent,
  SelectChangeEventDetail,
  ToggleChangeEventDetail,
} from "@ionic/core";
import {
  IonButton,
  IonContent,
  IonIcon,
  IonPage,
  IonSelect,
  IonSelectOption,
  IonToggle,
  IonAlert,
} from "@ionic/vue";
import {
  closeOutline,
  moonOutline,
  sunnyOutline,
  trashOutline,
  checkmark,
} from "ionicons/icons";
import { type Component, ref } from "vue";
import { useI18n } from "vue-i18n";
import AppHeader from "@/components/layout/AppHeader.vue";
import { useLayout } from "@/composables/useLayout";
import { player_plugin } from "@/plugins/PlayerPlugin";
import { showToast } from "@/utils";
import { useDatabase } from "@/database";
import { browser_plugin } from "@/plugins/BrowserPlugin";

const COOKIE_DOMAINS = [
  "spotify.com",
  "open.spotify.com",
  "accounts.spotify.com",
];

const LANGUAGES: Record<string, { text: string; flag: Component }> = {
  es_ES: { text: "Español", flag: EsFlagIcon },
  ca: { text: "Català", flag: CaFlagIcon },
  en: { text: "English", flag: GbFlagIcon },
  zh_CN: { text: "简体中文", flag: ZhFlagIcon },
  ar: { text: "العربية", flag: ArFlagIcon },
  it: { text: "Italiano", flag: ItFlagIcon },
  fr: { text: "Français", flag: FrFlagIcon },
  de: { text: "Deutsch", flag: DeFlagIcon },
  pt_PT: { text: "Português", flag: PtFlagIcon },
  ru: { text: "Русский", flag: RuFlagIcon },
  pl: { text: "Polski", flag: PlFlagIcon },
  nl: { text: "Nederlands", flag: NlFlagIcon },
  ja: { text: "日本語", flag: JaFlagIcon },
};

const db = useDatabase();
const layout = useLayout();

const { t, locale } = useI18n();

const show_erase_alert = ref(false);

const toggleDarkPalette = (
  event: IonToggleCustomEvent<ToggleChangeEventDetail<boolean>>,
) => {
  if (event.detail.checked) layout.setDarkTheme();
  else layout.setLightTheme();
};

const changeLanguage = (
  event: IonSelectCustomEvent<SelectChangeEventDetail<string>>,
) => {
  localStorage.setItem("lang", event.detail.value);
  locale.value = event.detail.value;
};

const unlinkSpotify = async () => {
  await browser_plugin.clearCookies({
    domains: COOKIE_DOMAINS,
  });
  showToast(t("spotify.unlinked"), "success", checkmark);
};

const clearCache = () => {
  player_plugin.clearCache();
  showToast(t("settings.cache_cleared"), "success", checkmark);
};

const erase = async () => {
  await browser_plugin.clearCookies({
    domains: COOKIE_DOMAINS,
  });
  await player_plugin.clearCache();

  const base = await appLocalDataDir();
  if (!(await exists(base))) return;

  const entries = await readDir(base);
  await Promise.all(
    entries.map(async (entry) => {
      const path = await join(base, entry.name);
      await remove(path, { recursive: true });
    }),
  );

  await db.remove();
  window.location.reload();
};
</script>

<template>
  <ion-page>
    <AppHeader />
    <ion-content fullscreen class="ion-padding">
      <div class="settings-container">
        <div>
          <div class="flex center-y" style="gap: 5px">
            <div>{{ t("settings.language") }}</div>
            <Component :is="LANGUAGES[locale].flag" height="24" />
          </div>
          <div>
            <ion-select
              interface="action-sheet"
              fill="outline"
              :cancel-text="t('generic.cancel')"
              :value="locale"
              @ion-change="changeLanguage"
            >
              <ion-select-option
                v-for="(lang, code) in LANGUAGES"
                :key="code"
                :value="code"
                >{{ lang.text }}</ion-select-option
              >
            </ion-select>
          </div>
        </div>

        <div>
          <div>{{ t("settings.theme") }}</div>
          <div class="toggle-dark-mode">
            <ion-icon :src="sunnyOutline" />
            <ion-toggle
              :checked="layout.state.isDarkTheme"
              @ion-change="toggleDarkPalette"
            />
            <ion-icon :src="moonOutline" />
          </div>
        </div>

        <div>
          <div>{{ t("spotify.unlink") }}</div>
          <div>
            <ion-button color="primary" shape="round" @click="unlinkSpotify">
              <div slot="icon-only" class="spotify-button-container">
                <div class="spotify-icon-background">
                  <SpotifyIcon />
                </div>
                <ion-icon :icon="closeOutline" class="close-icon-overlay" />
              </div>
            </ion-button>
          </div>
        </div>

        <div>
          <div>{{ t("settings.cache") }}</div>
          <div>
            <ion-button color="primary" shape="round" @click="clearCache">
              <ion-icon slot="icon-only" :icon="trashOutline" />
            </ion-button>
          </div>
        </div>

        <div>
          <div>{{ t("settings.erase_all") }}</div>
          <div>
            <ion-button
              color="danger"
              shape="round"
              @click="show_erase_alert = true"
            >
              <ion-icon slot="icon-only" :icon="trashOutline" />
            </ion-button>
          </div>
        </div>
      </div>

      <ion-alert
        :is-open="show_erase_alert"
        :header="t('settings.erase.header')"
        :message="t('settings.erase.message')"
        :buttons="[
          {
            text: t('generic.no'),
            role: 'cancel',
            handler: () => {
              show_erase_alert = false;
            },
          },
          {
            text: t('generic.yes'),
            role: 'confirm',
            handler: () => {
              erase();
            },
          },
        ]"
      ></ion-alert>
    </ion-content>
  </ion-page>
</template>

<style lang="scss" scoped>
.settings-container {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 10px 5px;
}

.settings-container > div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px;
  min-height: 75px;

  > div:first-child {
    flex: 4;
  }

  > div:nth-child(2) {
    flex: 2;
    display: flex;
    justify-content: center;
  }
}

.toggle-dark-mode {
  font-size: 18px;
  display: flex;
  align-items: center;
  gap: 5px;
}

.spotify-button-container {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
}

.spotify-icon-background {
  width: 20px;
  height: 20px;
}

.close-icon-overlay {
  position: absolute;
  font-size: 26px;
  color: var(--ion-color-danger, #eb445a);
  pointer-events: none;
}
</style>
