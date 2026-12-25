import { LocalDate } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  CalendarMath,
  CalendarSpec,
  DesignColor,
  DesignFormat,
  DesignGeometry,
  DesignPresets,
  ImageCrop,
  Placement,
  Point,
  Rect,
} from '../src/index.ts'

const close = (actual: number, expected: number, eps = 0.02) =>
  expect(Math.abs(actual - expected), `${actual} ≈ ${expected}`).toBeLessThanOrEqual(eps)

describe('design model & geometry', () => {
  it('colours parse, normalise and reject garbage', () => {
    expect(DesignColor.of('#ABC')).toEqual({ ok: true, value: '#aabbcc' })
    expect(DesignColor.of(' #4F46E5 ')).toEqual({ ok: true, value: '#4f46e5' })
    expect(DesignColor.of('red').ok).toBe(false)
    expect(DesignColor.of('#12345g').ok).toBe(false)
    expect(DesignColor.fromRgb(255, 0, 16)).toBe('#ff0010')
  })

  it('format boxes include bleed, safe margin and the binding strip', () => {
    const f = DesignPresets.format('WallCalendar')
    expect(DesignFormat.bleedBox(f)).toEqual(Rect.make(-3, -3, 216, 303))
    expect(DesignFormat.safeBox(f).y).toBe(10) // binding (10 mm) is deeper than the 8 mm safe margin
    expect(DesignFormat.bindingZone(f)?.height).toBe(13)
  })

  it('rotated frames report correct bounds and hit-testing', () => {
    const frame = Placement.make(0, 0, 20, 10, 90)
    const b = Placement.bounds(frame)
    close(b.width, 10)
    close(b.height, 20)
    close(b.x, 5)
    close(b.y, -5)
    expect(Placement.contains(frame, Point.make(10, -4))).toBe(true)
    expect(Placement.contains(frame, Point.make(1, 1))).toBe(false)
  })

  it('resizing an unrotated frame from the SE handle keeps the NW corner', () => {
    expect(DesignGeometry.resize(Placement.make(10, 10, 40, 20), 'SE', Point.make(70, 50), false, false)).toEqual(
      Placement.make(10, 10, 60, 40),
    )
  })

  it('aspect-locked corner resize scales uniformly', () => {
    const res = DesignGeometry.resize(Placement.make(0, 0, 40, 20), 'SE', Point.make(80, 25), true, false)
    close(res.width / res.height, 2)
    expect([res.x, res.y]).toEqual([0, 0])
  })

  it('resizing a rotated frame keeps the opposite corner fixed in page space', () => {
    const start = Placement.make(50, 50, 40, 20, 30)
    const anchor = Placement.corners(start)[0]! // NW corner stays put when dragging SE
    const pointer = DesignGeometry.rotateAround(Point.make(start.x + 60, start.y + 35), Placement.center(start), 30)
    const res = DesignGeometry.resize(start, 'SE', pointer, false, false)
    const newNw = Placement.corners(res)[0]!
    close(newNw.x, anchor.x, 0.05)
    close(newNw.y, anchor.y, 0.05)
    close(res.width, 60, 0.05)
    close(res.height, 35, 0.05)
  })

  it('rotation snaps to right angles and 15° steps', () => {
    const frame = Placement.make(0, 0, 10, 10)
    expect(DesignGeometry.rotate(frame, Point.make(5, -20), false).rotation).toBe(0)
    expect(DesignGeometry.rotate(frame, Point.make(30, 6), false).rotation).toBe(90)
    expect(DesignGeometry.rotate(frame, Point.make(20, -9), true).rotation).toBe(45)
  })

  it('snapping pulls a moving box onto the page centre line', () => {
    const f = DesignPresets.format('Flyer')
    const box = Rect.make(10, 10, 20, 20)
    const res = DesignGeometry.snapMove(box, 53.5, 0, DesignGeometry.snapLines(f, []), 2)
    close(Rect.centerX(box) + res.dx, f.trimWidthMm / 2)
    expect(res.guides.map(g => g.axis)).toContain('Vertical')
  })

  it('image placement covers the frame and reports effective DPI', () => {
    const frame = Placement.make(0, 0, 100, 50)
    const p = DesignGeometry.imagePlacement(frame, ImageCrop.make(), 2000, 2000)
    close(p.width, 100)
    close(p.height, 100)
    close(p.y, -25)
    // 2000 px over 100 mm (3.94 in) ≈ 508 DPI
    expect(DesignGeometry.effectiveDpi(frame, ImageCrop.make(), 2000, 2000)).toBe(508)
    expect(DesignGeometry.effectiveDpi(frame, ImageCrop.make({ zoom: 2 }), 2000, 2000)).toBe(254)
  })
})

describe('calendar math', () => {
  it('month grids start on the right weekday and know ISO weeks', () => {
    const spec = CalendarSpec.make(2027, 2, { weekStart: 'Monday' })
    const rows = CalendarMath.monthGrid(spec)
    expect(rows[0]!.cells[0]!.day).toBe(1) // 1 Feb 2027 is a Monday
    expect(rows.flatMap(r => r.cells).filter(c => c.day !== undefined)).toHaveLength(28)
    expect(rows[0]!.isoWeek).toBe(5)
    expect(CalendarMath.monthGrid({ ...spec, weekStart: 'Sunday' })[0]!.cells[1]!.day).toBe(1)
  })

  it('Czech holidays include Easter Monday and Good Friday', () => {
    const h = CalendarMath.czechHolidays(2027)
    expect(CalendarMath.easterSunday(2027)).toBe(LocalDate.make(2027, 3, 28))
    expect(h).toEqual(expect.arrayContaining(['2027-03-29', '2027-03-26', '2027-10-28']))
    expect(new Set(h).size).toBe(13)
  })

  it('labels are localised', () => {
    expect(CalendarMath.monthName(3, 'Cs')).toBe('Březen')
    expect(CalendarMath.weekdayLabel('Monday', 0, 'En')).toBe('Mo')
    expect(CalendarMath.weekdayLabel('Sunday', 0, 'Cs')).toBe('Ne')
  })
})
