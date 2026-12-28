<script setup lang="ts">
import { useAuthStore } from '@/store/auth'
import SftpWorkspace from './SftpWorkspace.vue'

const auth = useAuthStore()
</script>

<template>
  <SftpWorkspace :key="auth.loginGeneration" :can-create="auth.hasPermission('sftp-admin:create')" />
</template>
