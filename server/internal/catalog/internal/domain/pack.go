package domain

import "errors"

const (
	PackIDBytes  = 32
	MaxPackBytes = 80 << 10
)

var (
	ErrPackID       = errors.New("pack id is 32 bytes")
	ErrPackEmpty    = errors.New("a pack has at least one byte")
	ErrPackTooLarge = errors.New("pack is larger than 80 KiB")
	ErrPackQuota    = errors.New("account pack limit reached")
)

func CheckPack(id, ciphertext []byte) error {
	switch {
	case len(id) != PackIDBytes:
		return ErrPackID
	case len(ciphertext) == 0:
		return ErrPackEmpty
	case len(ciphertext) > MaxPackBytes:
		return ErrPackTooLarge
	}
	return nil
}

func CheckPackID(id []byte) error {
	if len(id) != PackIDBytes {
		return ErrPackID
	}
	return nil
}

// CheckPackQuota takes the number of packs the account already stores and the most it may own.
func CheckPackQuota(stored int64, limit int) error {
	if stored >= int64(limit) {
		return ErrPackQuota
	}
	return nil
}
