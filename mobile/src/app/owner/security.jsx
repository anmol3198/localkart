import { useEffect, useState } from 'react'
import { KeyboardAvoidingView, Platform, Pressable, ScrollView, Text, View } from 'react-native'
import Ionicons from '@expo/vector-icons/Ionicons'
import { openPrivacy, openTerms } from '../../lib/legal.js'
import { router, useLocalSearchParams } from 'expo-router'
import api from '../../lib/api.js'
import { useAuth } from '../../lib/auth.jsx'
import { useToast } from '../../lib/toast.jsx'
import { confirm } from '../../lib/confirm.js'
import { PASSWORD_MSG, isValidPassword, passwordStrength } from '../../lib/validation.js'
import { colors, type } from '../../lib/theme.js'
import { Banner, Button, PasswordField, Section } from '../../components/ui.jsx'

const STRENGTH_COLOR = [colors.danger, colors.danger, colors.warning, colors.success, colors.success]
const empty = { currentPassword: '', newPassword: '', confirm: '' }

/** Change password, sign out other devices, or delete the shop. The first two give this device a fresh login token. */
export default function SecurityScreen() {
  const { login, logout } = useAuth()
  // forced: logged in with a temporary password from LocalKart, so only "choose a new password" is shown
  const forced = useLocalSearchParams().forced === '1'
  // Shops staff set up by phone: the owner confirms the Terms themselves along with their new password
  const [termsPending, setTermsPending] = useState(false)
  const [agreed, setAgreed] = useState(false)
  useEffect(() => {
    if (forced) api.get('/vendor/shop').then((s) => setTermsPending(Boolean(s.termsPending))).catch(() => {})
  }, [forced])
  const notify = useToast()
  const [form, setForm] = useState(empty)
  const [errors, setErrors] = useState({})
  const [error, setError] = useState('')
  const [busy, setBusy] = useState('')
  const [deletePassword, setDeletePassword] = useState('')
  const [deleteError, setDeleteError] = useState('')
  const set = (key) => (v) => { setForm({ ...form, [key]: v }); setErrors({ ...errors, [key]: undefined }); setError('') }
  const strength = passwordStrength(form.newPassword)

  const changePassword = async () => {
    const found = {}
    if (!form.currentPassword) found.currentPassword = 'Enter your current password'
    if (!isValidPassword(form.newPassword)) found.newPassword = PASSWORD_MSG
    else if (form.newPassword === form.currentPassword) found.newPassword = 'New password must be different from the current one'
    if (form.confirm !== form.newPassword) found.confirm = "Passwords don't match"
    if (forced && termsPending && !agreed) found.terms = 'Please accept the Terms of Use and Privacy Policy'
    setErrors(found)
    if (Object.keys(found).length) return
    setBusy('password')
    try {
      const data = await api.put('/vendor/password', { currentPassword: form.currentPassword, newPassword: form.newPassword, acceptTerms: forced && termsPending ? agreed : undefined })
      await login(data.token)
      setForm(empty)
      notify('Password changed. Other devices were logged out')
      router.back()
    } catch (e) {
      if (/current password/i.test(e.message)) setErrors({ currentPassword: e.message })
      else setError(e.message)
    } finally {
      setBusy('')
    }
  }

  const logoutOthers = async () => {
    if (!(await confirm('Log out of all other devices?', 'Every other phone, tablet or browser will need to log in again with your password.', 'Log them out'))) return
    setBusy('logout')
    try {
      const data = await api.post('/vendor/logout-all')
      await login(data.token)
      notify('Logged out of all other devices')
    } catch (e) {
      notify(e.message, 'error')
    } finally {
      setBusy('')
    }
  }

  const deleteShop = async () => {
    if (!deletePassword) return setDeleteError('Enter your password to confirm')
    if (!(await confirm('Delete your shop for good?', 'Your shop disappears from LocalKart straight away, and your account, items and activity numbers are deleted. You can’t undo this.', 'Delete shop'))) return
    setBusy('delete')
    try {
      await api.post('/vendor/account/delete', { password: deletePassword })
      router.dismissTo('/owner')
      await logout()
      notify('Your shop has been deleted')
    } catch (e) {
      setDeleteError(e.message)
      setBusy('')
    }
  }

  return (
    <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
      <ScrollView contentContainerStyle={{ padding: 16, gap: 16 }} keyboardShouldPersistTaps="handled">
        {forced ? <Banner kind="warning">You logged in with a temporary password from LocalKart. Choose your own password to open your dashboard.</Banner> : null}
        <Section icon="lock-closed-outline" title={forced ? 'Choose your new password' : 'Change password'} subtitle={forced ? 'Enter the temporary password you were given, then your new one' : 'Other devices are logged out when you change it'}>
          {error ? <Banner kind="error">{error}</Banner> : null}
          <PasswordField label={forced ? 'Temporary password' : 'Current password'} value={form.currentPassword} onChangeText={set('currentPassword')} autoComplete="current-password" error={errors.currentPassword} />
          <PasswordField label="New password" value={form.newPassword} onChangeText={set('newPassword')} autoComplete="new-password" error={errors.newPassword} hint="At least 8 characters, with letters and numbers" />
          {form.newPassword ? (
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: 10 }}>
              <View style={{ flex: 1, height: 6, borderRadius: 3, backgroundColor: colors.border, overflow: 'hidden' }}>
                <View style={{ width: `${Math.max(8, (strength.score / 4) * 100)}%`, height: '100%', backgroundColor: STRENGTH_COLOR[strength.score] }} />
              </View>
              <Text style={{ fontSize: 12, fontWeight: '800', color: STRENGTH_COLOR[strength.score], minWidth: 60 }}>{strength.label}</Text>
            </View>
          ) : null}
          <PasswordField label="Confirm new password" value={form.confirm} onChangeText={set('confirm')} autoComplete="new-password" error={errors.confirm} />
          {forced && termsPending ? (
            <View style={{ gap: 4 }}>
              <Pressable onPress={() => { setAgreed(!agreed); setErrors({ ...errors, terms: undefined }) }} style={{ flexDirection: 'row', gap: 10, alignItems: 'flex-start' }}
                accessibilityRole="checkbox" accessibilityState={{ checked: agreed }}>
                <Ionicons name={agreed ? 'checkbox' : 'square-outline'} size={24} color={errors.terms ? colors.danger : agreed ? colors.primary : colors.textMuted} />
                <Text style={{ flex: 1, color: colors.text, fontSize: 14, lineHeight: 20 }}>
                  I own this shop or am allowed to list it, and I agree to LocalKart’s{' '}
                  <Text style={{ color: colors.primary, fontWeight: '700', textDecorationLine: 'underline' }} onPress={openTerms}>Terms of Use</Text> and{' '}
                  <Text style={{ color: colors.primary, fontWeight: '700', textDecorationLine: 'underline' }} onPress={openPrivacy}>Privacy Policy</Text>.
                </Text>
              </Pressable>
              {errors.terms ? <Text style={{ color: colors.danger, fontSize: 12, marginLeft: 34 }}>{errors.terms}</Text> : null}
            </View>
          ) : null}
          <Button icon="lock-closed" title="Change password" loading={busy === 'password'} onPress={changePassword} />
        </Section>

        {forced ? (
          <Button variant="ghost" icon="log-out-outline" title="Log out" onPress={async () => { await logout(); router.dismissTo('/owner') }} />
        ) : (
          <>
          <Section icon="phone-portrait-outline" title="Other devices" subtitle="Lost a phone or logged in somewhere else?">
            <Text style={type.muted}>Log out everywhere except this phone. You stay logged in here.</Text>
            <Button variant="outline" icon="log-out-outline" title="Log out other devices" loading={busy === 'logout'} onPress={logoutOthers} />
          </Section>

          <Section icon="trash-outline" title="Delete my shop" subtitle="Permanently removes your shop, items and activity numbers">
            <Text style={type.muted}>This can’t be undone. To list the shop again you’d need to register again.</Text>
            <PasswordField label="Your password" value={deletePassword} onChangeText={(v) => { setDeletePassword(v); setDeleteError('') }} autoComplete="current-password" error={deleteError} />
            <Button variant="danger" icon="trash" title="Delete my shop" loading={busy === 'delete'} onPress={deleteShop} />
          </Section>
          </>
        )}
      </ScrollView>
    </KeyboardAvoidingView>
  )
}
