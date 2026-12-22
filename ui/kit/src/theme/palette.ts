/** One themable color token, emitted as `--mp-<name>` with a light and a dark value. */
export type Token = { name: string; light: string; dark: string }

const registry: Token[] = []
const token = (name: string, light: string, dark: string): string => {
  registry.push({ name, light, dark })
  return `var(--mp-${name})`
}

/** The colors to use in `style`: CSS variables that follow the light / dark theme. */
export const Palette = {
  // Surfaces
  canvas: token('canvas', '#F6F7FB', '#0B0F19'),
  surface: token('surface', '#FFFFFF', '#111827'),
  surfaceAlt: token('surface-alt', '#F3F5F9', '#161F31'),
  surfaceHover: token('surface-hover', '#ECEFF5', '#1E293B'),
  edge: token('border', '#E3E7EE', '#232E42'),
  edgeStrong: token('border-strong', '#CBD2DD', '#334155'),
  // Text
  ink: token('ink', '#0F172A', '#E6EAF1'),
  inkSecondary: token('ink-secondary', '#475569', '#B3BECD'),
  inkMuted: token('ink-muted', '#64748B', '#8592A6'),
  // Brand (indigo)
  brand: token('brand', '#4F46E5', '#6366F1'),
  brandHover: token('brand-hover', '#4338CA', '#7C83F7'),
  brandSoft: token('brand-soft', '#EEF2FF', 'rgba(99, 102, 241, 0.16)'),
  brandBorder: token('brand-border', '#C7D2FE', 'rgba(129, 140, 248, 0.40)'),
  brandDark: token('brand-ink', '#3730A3', '#C7D2FE'),
  // Semantic
  emerald: token('emerald', '#059669', '#10B981'),
  emeraldSoft: token('emerald-soft', '#ECFDF5', 'rgba(16, 185, 129, 0.14)'),
  emeraldBorder: token('emerald-border', '#A7F3D0', 'rgba(16, 185, 129, 0.36)'),
  emeraldInk: token('emerald-ink', '#065F46', '#6EE7B7'),
  amber: token('amber', '#D97706', '#F59E0B'),
  amberSoft: token('amber-soft', '#FFFBEB', 'rgba(245, 158, 11, 0.14)'),
  amberBorder: token('amber-border', '#FDE68A', 'rgba(245, 158, 11, 0.36)'),
  amberInk: token('amber-ink', '#92400E', '#FCD34D'),
  rose: token('rose', '#DC2626', '#EF4444'),
  roseSoft: token('rose-soft', '#FEF2F2', 'rgba(239, 68, 68, 0.14)'),
  roseBorder: token('rose-border', '#FECACA', 'rgba(239, 68, 68, 0.38)'),
  roseInk: token('rose-ink', '#991B1B', '#FCA5A5'),
  violet: token('violet', '#7C3AED', '#A78BFA'),
  violetSoft: token('violet-soft', '#F5F3FF', 'rgba(139, 92, 246, 0.16)'),
  sky: token('sky', '#0284C7', '#38BDF8'),
  skySoft: token('sky-soft', '#F0F9FF', 'rgba(14, 165, 233, 0.14)'),
  // Customer tiers
  silverBg: token('silver-bg', '#E0F2FE', 'rgba(14, 165, 233, 0.16)'),
  silverBorder: token('silver-border', '#7DD3FC', 'rgba(56, 189, 248, 0.42)'),
  silverInk: token('silver-ink', '#0369A1', '#7DD3FC'),
  goldBg: token('gold-bg', '#FEF3C7', 'rgba(234, 179, 8, 0.16)'),
  goldBorder: token('gold-border', '#FCD34D', 'rgba(250, 204, 21, 0.42)'),
  goldInk: token('gold-ink', '#B45309', '#FDE047'),
  platinumBg: token('platinum-bg', '#F3E8FF', 'rgba(168, 85, 247, 0.16)'),
  platinumBorder: token('platinum-border', '#C4B5FD', 'rgba(192, 132, 252, 0.42)'),
  platinumInk: token('platinum-ink', '#6D28D9', '#D8B4FE'),
  // Overlays, glass & elevation
  backdrop: token('backdrop', 'rgba(15, 23, 42, 0.42)', 'rgba(2, 6, 23, 0.66)'),
  glassHeader: token('glass', 'rgba(255, 255, 255, 0.82)', 'rgba(11, 15, 25, 0.78)'),
  shadowSubtle: token('shadow-sm', 'rgba(15, 23, 42, 0.06)', 'rgba(0, 0, 0, 0.30)'),
  shadowMedium: token('shadow-md', 'rgba(15, 23, 42, 0.10)', 'rgba(0, 0, 0, 0.42)'),
  shadowStrong: token('shadow-lg', 'rgba(15, 23, 42, 0.18)', 'rgba(0, 0, 0, 0.60)'),
  focusRing: token('focus-ring', 'rgba(79, 70, 229, 0.28)', 'rgba(129, 140, 248, 0.45)'),
  // Inverse surfaces (toasts, tooltips) stay dark-on-light in both themes
  inverseBg: token('inverse-bg', '#0F172A', '#1E293B'),
  inverseInk: token('inverse-ink', '#F8FAFC', '#F8FAFC'),
  // Static (non-themed) brand literals for gradients & illustrations that look right on both themes
  brandStatic: '#4F46E5',
  brandDeep: '#312E81',
  violetStatic: '#7C3AED',
  skyStatic: '#0284C7',
  onBrand: '#FFFFFF',
}

/** All themable tokens, in declaration order. */
export const paletteTokens: readonly Token[] = registry
