import { useState } from 'react'
import { Link as RouterLink } from 'react-router-dom'
import {
  Alert, Box, Button, Card, Checkbox, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel,
  FormHelperText, Link, Stack, Switch, TextField, Typography,
} from '@mui/material'
import AddBusinessIcon from '@mui/icons-material/AddBusiness'
import PersonIcon from '@mui/icons-material/Person'
import adminApi from './adminApi.js'
import { errorMessage } from '../lib/api.js'
import { EMAIL_MSG, NAME_MSG, emailSuggestion, isValidEmail, isValidName } from '../lib/validation.js'
import ShopForm, { cleanShop, emptyShop, validateShop } from '../components/ShopForm.jsx'
import FormSection from '../components/FormSection.jsx'
import { TemporaryPasswordPanel } from './ResetShopPassword.jsx'

const emptyOwner = { ownerName: '', email: '' }

function validateOwner(o) {
  const e = {}
  if (!o.ownerName.trim()) e.ownerName = 'Owner name is required'
  else if (!isValidName(o.ownerName)) e.ownerName = NAME_MSG
  if (!o.email.trim()) e.email = 'Email is required: it’s how the owner logs in'
  else if (!isValidEmail(o.email.trim())) e.email = EMAIL_MSG
  return e
}

/**
 * Staff set up a shop for an owner who sent their details by phone or WhatsApp, so nobody has to visit.
 * The owner gets a one-time temporary password and confirms the Terms themselves at the first login.
 */
export default function AdminSetupShop() {
  const [owner, setOwner] = useState(emptyOwner)
  const [shop, setShop] = useState(emptyShop)
  const [agreed, setAgreed] = useState(false)
  const [goLive, setGoLive] = useState(true)
  const [errors, setErrors] = useState({})
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [result, setResult] = useState(null)
  const setO = (key) => (e) => { setOwner({ ...owner, [key]: e.target.value }); setErrors({ ...errors, [key]: undefined }) }
  const suggestion = isValidEmail(owner.email.trim()) ? emailSuggestion(owner.email.trim()) : null

  const submit = async (e) => {
    e.preventDefault()
    const found = { ...validateOwner(owner), ...validateShop(shop) }
    if (!agreed) found.agreed = 'Ask the owner and tick this first'
    setErrors(found)
    if (Object.keys(found).length) {
      setError('Some details need fixing: see the highlighted fields')
      window.scrollTo({ top: 0, behavior: 'smooth' })
      return
    }
    setBusy(true)
    setError('')
    try {
      const { data } = await adminApi.post('/shops', {
        ...cleanShop(shop), ownerName: owner.ownerName.trim(), email: owner.email.trim().toLowerCase(), ownerAgreed: true, goLive,
      })
      setResult(data)
    } catch (err) {
      setError(errorMessage(err))
      window.scrollTo({ top: 0, behavior: 'smooth' })
    } finally {
      setBusy(false)
    }
  }

  const startOver = () => {
    setResult(null)
    setOwner(emptyOwner)
    setShop(emptyShop)
    setAgreed(false)
    setGoLive(true)
    setErrors({})
  }

  return (
    <Box component="form" onSubmit={submit} noValidate sx={{ maxWidth: 820 }}>
      <Stack spacing={2.5}>
        <Box>
          <Typography variant="h4" component="h1">Set up a shop</Typography>
          <Typography color="text.secondary">
            For an owner who sent their details by phone or WhatsApp. They get a temporary password and choose their own when they first log in.
          </Typography>
        </Box>
        <Alert severity="info" icon={false}>
          <b>What to collect from the owner:</b> their name and email, shop name, shop phone number, address, a location pin
          (ask them to share their location on WhatsApp), category, opening hours and whether they deliver.
        </Alert>
        {error && <Alert severity="error">{error}</Alert>}

        <FormSection icon={<PersonIcon />} title="Owner" subtitle="The owner logs in with this email">
          <Stack spacing={2}>
            <TextField label="Owner’s name" required value={owner.ownerName} onChange={setO('ownerName')} error={Boolean(errors.ownerName)} helperText={errors.ownerName} />
            <Box>
              <TextField label="Owner’s email" type="email" required fullWidth value={owner.email} onChange={setO('email')} error={Boolean(errors.email)}
                helperText={errors.email || 'No email? Help them create a free Gmail first'} />
              {suggestion && (
                <Alert severity="warning" sx={{ mt: 1 }} action={<Button color="inherit" size="small" onClick={() => setOwner({ ...owner, email: suggestion })}>Use it</Button>}>
                  Did you mean <b>{suggestion}</b>?
                </Alert>
              )}
            </Box>
          </Stack>
        </FormSection>

        <ShopForm value={shop} onChange={setShop} errors={errors} />

        <Card sx={{ p: { xs: 2, sm: 3 } }}>
          <Stack spacing={1.5}>
            <Box>
              <FormControlLabel
                control={<Checkbox checked={agreed} onChange={(e) => { setAgreed(e.target.checked); setErrors({ ...errors, agreed: undefined }) }} />}
                label={<Typography variant="body2">
                  I confirmed with the owner that they own this shop (or may list it) and they agreed to LocalKart’s{' '}
                  <Link component={RouterLink} to="/terms" target="_blank" rel="noopener">Terms of Use</Link> and{' '}
                  <Link component={RouterLink} to="/privacy" target="_blank" rel="noopener">Privacy Policy</Link>.
                  They’ll confirm it themselves at their first login.
                </Typography>}
                sx={{ alignItems: 'flex-start', '& .MuiCheckbox-root': { mt: -0.75 } }}
              />
              {errors.agreed && <FormHelperText error sx={{ ml: 4 }}>{errors.agreed}</FormHelperText>}
            </Box>
            <FormControlLabel
              control={<Switch checked={goLive} onChange={(e) => setGoLive(e.target.checked)} />}
              label={<Typography variant="body2"><b>Show to customers now.</b> Turn off to leave it in the review queue instead.</Typography>}
            />
            <Button type="submit" variant="contained" size="large" disabled={busy} sx={{ alignSelf: 'flex-start' }}
              startIcon={busy ? <CircularProgress size={18} color="inherit" /> : <AddBusinessIcon />}>
              {busy ? 'Setting up…' : 'Set up shop'}
            </Button>
          </Stack>
        </Card>
      </Stack>

      <Dialog open={Boolean(result)} maxWidth="xs" fullWidth>
        {result && (
          <>
            <DialogTitle>{result.login.shopName} is set up</DialogTitle>
            <DialogContent>
              <Stack spacing={2}>
                <Typography variant="body2" color="text.secondary">
                  {goLive ? 'It’s live for customers now.' : 'It’s in the review queue, hidden from customers.'} Send the owner their login:
                </Typography>
                <TemporaryPasswordPanel result={result.login} email={result.email} />
                <Typography variant="body2" color="text.secondary">
                  Next, help them add items: after logging in they tap <b>Quick add</b> to tick common items or paste their price list.
                </Typography>
              </Stack>
            </DialogContent>
            <DialogActions sx={{ px: 3, pb: 2 }}>
              <Button component={RouterLink} to={`/admin/shops?open=${result.shopId}`}>View shop</Button>
              <Button variant="contained" onClick={startOver}>Set up another</Button>
            </DialogActions>
          </>
        )}
      </Dialog>
    </Box>
  )
}
