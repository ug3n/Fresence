package domain

import "time"

// DayOf is the UTC day t falls in, as its midnight.
func DayOf(t time.Time) time.Time {
	year, month, day := t.UTC().Date()
	return time.Date(year, month, day, 0, 0, 0, 0, time.UTC)
}
