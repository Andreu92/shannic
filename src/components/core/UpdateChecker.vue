<script setup lang="ts">
import { IonAlert } from "@ionic/vue";
import { onMounted, reactive } from "vue";
import pack from "../../../package.json";
import { useI18n } from "vue-i18n";
import { GITHUB_API_URL, GITHUB_BASE_URL } from "@/constants";
import { showToast } from "@/utils";
import { fetch as tauriFetch } from "@tauri-apps/plugin-http";
import { browser_plugin } from "@/plugins/BrowserPlugin";

const { t } = useI18n();

const REPO_PATH = "/Andreu92/shannic";

const update: { available: boolean; version: string; url: string } = reactive({
  available: false,
  version: `v${pack.version}`,
  url: GITHUB_BASE_URL + REPO_PATH,
});

const checkForUpdate = async () => {
  const last_update_check_date = localStorage.getItem("last_update_check_date");
  if (
    !last_update_check_date ||
    Date.now() - parseInt(last_update_check_date) > 24 * 60 * 60 * 1000
  ) {
    try {
      const response: Response = await tauriFetch(
        `${GITHUB_API_URL + REPO_PATH}/releases/latest`,
        {
          headers: {
            "X-GitHub-Api-Version": "2022-11-28",
          },
        },
      );

      const data = await response.json();

      update.version = data.tag_name;
      const current_version = `v${pack.version}`;

      if (update.version && update.version !== current_version) {
        update.available = true;
        update.url = data.html_url;
      }

      localStorage.setItem("last_update_check_date", Date.now().toString()); 
    } catch (e) {
      console.error(e);
      showToast(t("settings.update_error"));
    }
  }
};

const onClickConfirmUpdate = () => {
  browser_plugin.open(update.url);
  update.available = false;
};

onMounted(() => {
  checkForUpdate();
});
</script>

<template>
  <ion-alert
    :is-open="update.available"
    :header="t('update.title')"
    :message="t('update.message', [update.version])"
    :buttons="[
      {
        text: t('generic.no'),
        role: 'cancel',
        handler: () => {
          update.available = false;
        },
      },
      {
        text: t('generic.yes'),
        role: 'confirm',
        handler: onClickConfirmUpdate,
      },
    ]"
  ></ion-alert>
</template>
