import { useEffect, useMemo, useState } from 'react'
import {
  Alert, Box, Button, Checkbox, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, InputAdornment,
  MenuItem, Stack, Tab, Tabs, TextField, Typography, useMediaQuery, useTheme,
} from '@mui/material'
import BoltIcon from '@mui/icons-material/Bolt'
import CloseIcon from '@mui/icons-material/Close'
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutlined'
import api, { errorMessage } from '../lib/api.js'

const EXAMPLE = 'Toor dal 1kg - 150\nMilk 500ml ₹28\nSugar 45/kg\nEggs 6 pcs Rs 45'
const validPrice = (p) => p !== '' && p != null && !Number.isNaN(Number(p)) && Number(p) >= 0 && Number(p) <= 1000000

/** One row in either list: tick it, adjust the price, then add everything ticked in one go. */
function ItemRow({ row, onChange, onRemove }) {
  const priceOk = validPrice(row.price)
  return (
    <Stack direction="row" spacing={1} sx={{ alignItems: 'center', py: 0.75, borderBottom: 1, borderColor: 'divider', opacity: row.on ? 1 : 0.55 }}>
      <Checkbox checked={row.on} onChange={(e) => onChange({ on: e.target.checked })} slotProps={{ input: { 'aria-label': `Add ${row.name}` } }} sx={{ p: 0.5 }} />
      <Box sx={{ flex: 1, minWidth: 0 }}>
        <Typography variant="body2" sx={{ fontWeight: 600 }} noWrap title={row.name}>{row.name}</Typography>
        <Typography variant="caption" color="text.secondary">{row.unit}{row.category ? ` · ${row.category}` : ''}</Typography>
        {row.problem && <Typography variant="caption" color="error" sx={{ display: 'block' }}>{row.problem}</Typography>}
      </Box>
      <TextField
        size="small" type="number" value={row.price ?? ''} onChange={(e) => onChange({ price: e.target.value, on: true, problem: null })}
        error={row.on && !priceOk} sx={{ width: 110 }}
        slotProps={{ input: { startAdornment: <InputAdornment position="start">₹</InputAdornment> }, htmlInput: { min: 0, step: '0.5', 'aria-label': `Price of ${row.name}` } }}
      />
      {onRemove && <IconButton size="small" aria-label={`Remove ${row.name}`} onClick={onRemove}><DeleteOutlineIcon fontSize="small" /></IconButton>}
    </Stack>
  )
}

/**
 * Quick add: list a shop's basics in a minute, either by ticking common items for its category
 * (with suggested prices to adjust) or by pasting a price list as shopkeepers type it on WhatsApp.
 */
export default function QuickAddItems({ open, onClose, onAdded }) {
  const theme = useTheme()
  const fullScreen = useMediaQuery(theme.breakpoints.down('sm'))
  const [tab, setTab] = useState(0)
  const [category, setCategory] = useState('')
  const [categories, setCategories] = useState([])
  const [common, setCommon] = useState(null)
  const [text, setText] = useState('')
  const [pasted, setPasted] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState('')

  const loadCommon = (c) => {
    setCommon(null)
    api.get('/vendor/products/starter', { params: c ? { category: c } : {} }).then(({ data }) => {
      setCategory(data.category)
      setCategories(data.categories)
      setCommon(data.items.map((i) => ({ name: i.name, unit: i.unit, price: i.price, category: i.section, on: false })))
    }).catch((e) => { setCommon([]); setError(errorMessage(e)) })
  }

  useEffect(() => {
    if (!open) return
    setError('')
    loadCommon('')
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  const rows = tab === 0 ? common : pasted
  const setRows = tab === 0 ? setCommon : setPasted
  const picked = useMemo(() => (rows || []).filter((r) => r.on), [rows])
  const bad = picked.filter((r) => !validPrice(r.price) || r.problem)

  const update = (i, patch) => setRows((list) => list.map((r, j) => (j === i ? { ...r, ...patch } : r)))
  const allOn = rows?.length > 0 && rows.every((r) => r.on)

  const read = async () => {
    setBusy('parse')
    setError('')
    try {
      const { data } = await api.post('/vendor/products/parse', { text })
      setPasted(data.map((r) => ({ name: r.name || r.text, unit: r.unit, price: r.price ?? '', category: '', problem: r.problem, on: !r.problem })))
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setBusy('')
    }
  }

  const add = async () => {
    if (!picked.length) return setError('Tick at least one item')
    if (bad.length) return setError(`Fix the price for ${bad.length === 1 ? `"${bad[0].name}"` : `${bad.length} items`} first`)
    setBusy('add')
    setError('')
    try {
      const items = picked.map((r) => ({ name: r.name, unit: r.unit, price: Number(r.price), category: r.category || undefined, inStock: true }))
      const { data } = await api.post('/vendor/products/bulk', { items })
      onAdded(data)
      setText('')
      setPasted(null)
      onClose()
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setBusy('')
    }
  }

  return (
    <Dialog open={open} onClose={busy ? undefined : onClose} fullScreen={fullScreen} maxWidth="sm" fullWidth>
      <DialogTitle sx={{ display: 'flex', alignItems: 'center', gap: 1, pr: 6 }}>
        <BoltIcon color="secondary" /> Quick add items
        <IconButton aria-label="Close" onClick={onClose} disabled={Boolean(busy)} sx={{ position: 'absolute', right: 12, top: 12 }}><CloseIcon /></IconButton>
      </DialogTitle>
      <Tabs value={tab} onChange={(_e, v) => { setTab(v); setError('') }} variant="fullWidth" sx={{ borderBottom: 1, borderColor: 'divider' }}>
        <Tab label="Common items" />
        <Tab label="Paste a list" />
      </Tabs>
      <DialogContent sx={{ minHeight: 360 }}>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        {tab === 0 && (
          <Stack spacing={1.5}>
            <Stack direction="row" spacing={1.5} sx={{ alignItems: 'center' }}>
              <TextField select size="small" label="Shop type" value={category} onChange={(e) => loadCommon(e.target.value)} sx={{ flex: 1 }}>
                {categories.map((c) => <MenuItem key={c} value={c}>{c}</MenuItem>)}
                {category && !categories.includes(category) && <MenuItem value={category}>{category}</MenuItem>}
              </TextField>
              <Button size="small" onClick={() => setCommon((l) => l.map((r) => ({ ...r, on: !allOn })))} disabled={!common?.length}>{allOn ? 'Untick all' : 'Tick all'}</Button>
            </Stack>
            <Typography variant="body2" color="text.secondary">Tick what you sell. Prices are only suggestions: change them to yours.</Typography>
            {common === null && <CircularProgress sx={{ alignSelf: 'center', my: 4 }} />}
            {common?.length === 0 && <Alert severity="info">No common items for this shop type yet. Use “Paste a list” instead.</Alert>}
            <Box>{common?.map((r, i) => <ItemRow key={`${r.name}|${r.unit}`} row={r} onChange={(p) => update(i, p)} />)}</Box>
          </Stack>
        )}
        {tab === 1 && (
          <Stack spacing={1.5}>
            {!pasted ? (
              <>
                <Typography variant="body2" color="text.secondary">
                  Paste or type your price list, one item per line: name, size and price. A list copied from WhatsApp works too.
                </Typography>
                <TextField multiline minRows={8} value={text} onChange={(e) => setText(e.target.value)} placeholder={EXAMPLE}
                  slotProps={{ htmlInput: { 'aria-label': 'Item list', maxLength: 20000 } }} />
                <Button variant="contained" onClick={read} disabled={!text.trim() || busy === 'parse'} startIcon={busy === 'parse' ? <CircularProgress size={16} color="inherit" /> : null} sx={{ alignSelf: 'flex-start' }}>
                  Read my list
                </Button>
              </>
            ) : (
              <>
                <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
                  <Typography variant="body2" color="text.secondary">Check each item. Lines we couldn’t read are unticked.</Typography>
                  <Button size="small" onClick={() => setPasted(null)}>Edit list</Button>
                </Stack>
                <Box>{pasted.map((r, i) => <ItemRow key={i} row={r} onChange={(p) => update(i, p)} onRemove={() => setPasted((l) => l.filter((_x, j) => j !== i))} />)}</Box>
              </>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions sx={{ px: 3, py: 2, borderTop: 1, borderColor: 'divider' }}>
        <Typography variant="body2" color="text.secondary" sx={{ mr: 'auto' }}>{picked.length} selected</Typography>
        <Button onClick={onClose} disabled={Boolean(busy)}>Cancel</Button>
        <Button variant="contained" onClick={add} disabled={!picked.length || busy === 'add'} startIcon={busy === 'add' ? <CircularProgress size={16} color="inherit" /> : null}>
          Add {picked.length || ''} item{picked.length === 1 ? '' : 's'}
        </Button>
      </DialogActions>
    </Dialog>
  )
}
