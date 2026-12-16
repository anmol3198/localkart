import { useEffect, useMemo, useState } from 'react'
import { ActivityIndicator, KeyboardAvoidingView, Platform, Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native'
import { router } from 'expo-router'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import Ionicons from '@expo/vector-icons/Ionicons'
import api from '../../lib/api.js'
import { useToast } from '../../lib/toast.jsx'
import { colors, type } from '../../lib/theme.js'
import { Banner, Button, Chip, Field } from '../../components/ui.jsx'

const EXAMPLE = 'Toor dal 1kg - 150\nMilk 500ml ₹28\nSugar 45/kg\nEggs 6 pcs Rs 45'
const validPrice = (p) => p !== '' && p != null && !Number.isNaN(Number(p)) && Number(p) >= 0 && Number(p) <= 1000000

function ItemRow({ row, onChange, onRemove }) {
  const bad = row.on && !validPrice(row.price)
  return (
    <View style={[styles.row, !row.on && { opacity: 0.55 }]}>
      <Pressable onPress={() => onChange({ on: !row.on })} hitSlop={8} accessibilityRole="checkbox" accessibilityState={{ checked: row.on }} accessibilityLabel={`Add ${row.name}`}>
        <Ionicons name={row.on ? 'checkbox' : 'square-outline'} size={26} color={row.on ? colors.primary : colors.textMuted} />
      </Pressable>
      <Pressable style={{ flex: 1 }} onPress={() => onChange({ on: !row.on })}>
        <Text style={{ fontWeight: '700', color: colors.text }} numberOfLines={1}>{row.name}</Text>
        <Text style={type.small}>{row.unit}{row.category ? ` · ${row.category}` : ''}</Text>
        {row.problem ? <Text style={[type.small, { color: colors.danger }]}>{row.problem}</Text> : null}
      </Pressable>
      <View style={[styles.price, bad && { borderColor: colors.danger }]}>
        <Text style={{ color: colors.textMuted }}>₹</Text>
        <TextInput value={row.price === '' || row.price == null ? '' : String(row.price)} onChangeText={(v) => onChange({ price: v, on: true, problem: null })}
          keyboardType="decimal-pad" style={{ flex: 1, fontSize: 15, color: colors.text, outlineStyle: 'none' }} accessibilityLabel={`Price of ${row.name}`} />
      </View>
      {onRemove ? <Pressable onPress={onRemove} hitSlop={8} accessibilityLabel={`Remove ${row.name}`}><Ionicons name="trash-outline" size={20} color={colors.textMuted} /></Pressable> : null}
    </View>
  )
}

/** Quick add: tick common items for the shop type, or paste a price list, then add them all at once. */
export default function QuickAddScreen() {
  const insets = useSafeAreaInsets()
  const notify = useToast()
  const [mode, setMode] = useState('common')
  const [category, setCategory] = useState('')
  const [categories, setCategories] = useState([])
  const [common, setCommon] = useState(null)
  const [text, setText] = useState('')
  const [pasted, setPasted] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState('')

  const fetchCommon = (c) => api.get('/vendor/products/starter', c ? { category: c } : undefined).then((data) => {
    setCategory(data.category)
    setCategories(data.categories)
    setCommon(data.items.map((i) => ({ name: i.name, unit: i.unit, price: i.price, category: i.section, on: false })))
  }).catch((e) => { setCommon([]); setError(e.message) })
  const loadCommon = (c) => { setCommon(null); fetchCommon(c) }
  useEffect(() => { fetchCommon('') }, [])

  const rows = mode === 'common' ? common : pasted
  const setRows = mode === 'common' ? setCommon : setPasted
  const picked = useMemo(() => (rows || []).filter((r) => r.on), [rows])
  const update = (i, patch) => setRows((list) => list.map((r, j) => (j === i ? { ...r, ...patch } : r)))

  const read = async () => {
    setBusy('parse')
    setError('')
    try {
      const data = await api.post('/vendor/products/parse', { text })
      setPasted(data.map((r) => ({ name: r.name || r.text, unit: r.unit, price: r.price ?? '', category: '', problem: r.problem, on: !r.problem })))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy('')
    }
  }

  const add = async () => {
    const bad = picked.filter((r) => !validPrice(r.price) || r.problem)
    if (bad.length) return setError(`Fix the price for ${bad.length === 1 ? `"${bad[0].name}"` : `${bad.length} items`} first`)
    setBusy('add')
    setError('')
    try {
      const items = picked.map((r) => ({ name: r.name, unit: r.unit, price: Number(r.price), category: r.category || undefined, inStock: true }))
      const { added, skipped } = await api.post('/vendor/products/bulk', { items })
      notify(added ? `${added} item${added === 1 ? '' : 's'} added${skipped.length ? ` (${skipped.length} you already had)` : ''}` : 'You already have all of those items', added ? 'success' : 'info')
      router.back()
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy('')
    }
  }

  return (
    <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
      <View style={styles.tabs}>
        {[['common', 'Common items'], ['paste', 'Paste a list']].map(([key, label]) => (
          <Pressable key={key} onPress={() => { setMode(key); setError('') }} style={[styles.tab, mode === key && styles.tabOn]} accessibilityRole="tab" accessibilityState={{ selected: mode === key }}>
            <Text style={{ fontWeight: '800', color: mode === key ? colors.primary : colors.textMuted }}>{label}</Text>
          </Pressable>
        ))}
      </View>
      <ScrollView contentContainerStyle={{ padding: 16, gap: 12 }} keyboardShouldPersistTaps="handled">
        {error ? <Banner kind="error">{error}</Banner> : null}
        {mode === 'common' ? (
          <>
            <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 8 }}>
              {categories.map((c) => <Chip key={c} label={c} selected={c === category} onPress={() => loadCommon(c)} />)}
            </ScrollView>
            <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
              <Text style={[type.muted, { flex: 1 }]}>Tick what you sell. Prices are suggestions: change them to yours.</Text>
              {common?.length ? (
                <Text style={{ color: colors.primary, fontWeight: '800' }} onPress={() => { const all = common.every((r) => r.on); setCommon(common.map((r) => ({ ...r, on: !all }))) }}>
                  {common.every((r) => r.on) ? 'Untick all' : 'Tick all'}
                </Text>
              ) : null}
            </View>
            {common === null ? <ActivityIndicator color={colors.primary} style={{ marginTop: 24 }} /> : null}
            {common?.length === 0 ? <Banner kind="info">No common items for this shop type yet. Use “Paste a list” instead.</Banner> : null}
            <View>{common?.map((r, i) => <ItemRow key={`${r.name}|${r.unit}`} row={r} onChange={(p) => update(i, p)} />)}</View>
          </>
        ) : !pasted ? (
          <>
            <Text style={type.muted}>Paste or type your price list, one item per line: name, size and price. A list copied from WhatsApp works too.</Text>
            <Field multiline value={text} onChangeText={setText} placeholder={EXAMPLE} style={{ minHeight: 180 }} maxLength={20000} accessibilityLabel="Item list" />
            <Button icon="sparkles-outline" title="Read my list" loading={busy === 'parse'} disabled={!text.trim()} onPress={read} />
          </>
        ) : (
          <>
            <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
              <Text style={[type.muted, { flex: 1 }]}>Check each item. Lines we couldn’t read are unticked.</Text>
              <Text style={{ color: colors.primary, fontWeight: '800' }} onPress={() => setPasted(null)}>Edit list</Text>
            </View>
            <View>{pasted.map((r, i) => <ItemRow key={i} row={r} onChange={(p) => update(i, p)} onRemove={() => setPasted((l) => l.filter((_x, j) => j !== i))} />)}</View>
          </>
        )}
      </ScrollView>
      <View style={[styles.footer, { paddingBottom: insets.bottom + 12 }]}>
        <Button flex size="lg" icon="flash" loading={busy === 'add'} disabled={!picked.length} title={picked.length ? `Add ${picked.length} item${picked.length === 1 ? '' : 's'}` : 'Tick items to add'} onPress={add} />
      </View>
    </KeyboardAvoidingView>
  )
}

const styles = StyleSheet.create({
  tabs: { flexDirection: 'row', backgroundColor: colors.card, borderBottomWidth: 1, borderBottomColor: colors.border },
  tab: { flex: 1, alignItems: 'center', paddingVertical: 14, borderBottomWidth: 3, borderBottomColor: 'transparent' },
  tabOn: { borderBottomColor: colors.primary },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingVertical: 10, borderBottomWidth: 1, borderBottomColor: colors.border },
  price: { flexDirection: 'row', alignItems: 'center', gap: 4, width: 96, height: 42, paddingHorizontal: 10, borderWidth: 1, borderColor: colors.border, borderRadius: 10, backgroundColor: colors.card },
  footer: { flexDirection: 'row', padding: 12, backgroundColor: colors.card, borderTopWidth: 1, borderTopColor: colors.border },
})
