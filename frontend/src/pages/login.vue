<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { Lock, User } from "@element-plus/icons-vue";
import { ElMessage } from "element-plus";
import { listOidcProviders } from "~/api/auth";
import { notifyError } from "~/api/http";
import type { OidcProvider } from "~/api/types";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const authStore = useAuthStore();
const route = useRoute();
const router = useRouter();
const providers = ref<OidcProvider[]>([]);

const form = ref({
  name: "",
  password: "",
});

async function handleLogin() {
  if (!form.value.name || !form.value.password) {
    ElMessage.warning(t("auth.inputUsernamePassword"));
    return;
  }
  try {
    await authStore.login(form.value.name, form.value.password);
  } catch (err: any) {
    notifyError(err, t("auth.loginFailed"));
  }
}

async function handleGuestLogin() {
  try {
    await authStore.loginAsGuest();
  } catch (err: any) {
    notifyError(err, t("auth.guestLoginFailed"));
  }
}

onMounted(async () => {
  void listOidcProviders().then((items) => {
    providers.value = items;
  }).catch(() => {});

  const { oidc: outcome, ...query } = route.query;
  if (typeof outcome !== "string") return;

  if (outcome === "denied") {
    ElMessage.info(t("auth.oidc.denied"));
  } else {
    const reason = ["token", "userinfo", "account"].includes(outcome) ? outcome : "callback";
    ElMessage.error(t(`auth.oidc.${reason}`));
  }
  await router.replace({ path: "/login", query });
});
</script>

<template>
  <div
    class="min-h-screen flex items-center justify-center bg-[var(--ep-fill-color-light)]"
  >
    <el-card class="w-96">
      <template #header>
        <div class="text-center text-xl font-bold">
          {{ t("auth.loginTitle") }}
        </div>
      </template>

      <el-form :model="form" label-position="top" @submit.prevent="handleLogin">
        <el-form-item :label="t('common.username')">
          <el-input
            v-model="form.name"
            :placeholder="t('common.placeholder.name')"
            :prefix-icon="User"
          />
        </el-form-item>

        <el-form-item :label="t('common.password')">
          <el-input
            v-model="form.password"
            type="password"
            :placeholder="t('common.placeholder.password')"
            :prefix-icon="Lock"
            show-password
          />
        </el-form-item>

        <el-form-item class="!mb-4">
          <el-button
            type="primary"
            native-type="submit"
            class="w-full"
            :loading="authStore.loading"
          >
            {{ t("auth.login") }}
          </el-button>
        </el-form-item>
      </el-form>

      <div v-if="providers.length" class="mb-4 flex flex-col gap-2">
        <el-button
          v-for="provider in providers"
          :key="provider.id"
          tag="a"
          :href="`/auth/${encodeURIComponent(provider.id)}/login`"
          class="!ml-0 w-full cursor-pointer"
        >
          {{ t("auth.oidc.signIn", { provider: provider.display_name }) }}
        </el-button>
      </div>

      <div class="text-center text-sm">
        <span class="text-[var(--ep-text-color-regular)]">{{
          t("auth.noAccount")
        }}</span>
        {{ " " }}
        <RouterLink
          to="/register"
          class="text-[var(--ep-color-primary)] hover:underline"
        >
          {{ t("auth.toRegister") }}
        </RouterLink>
      </div>

      <template #footer>
        <div class="flex items-center justify-between py-0.5">
          <span class="text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("auth.guestFooterHint") }}
          </span>
          <el-button
            type="primary"
            link
            class="!p-0 !text-xs font-medium"
            :loading="authStore.loading"
            @click="handleGuestLogin"
          >
            {{ t("auth.guestLoginAction") }}
          </el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>
