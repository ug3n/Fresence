//go:build windows

package startmenu

import (
	"context"
	"errors"
	"fmt"
	"runtime"
	"syscall"
	"unsafe"

	"github.com/go-ole/go-ole"
	winapi "golang.org/x/sys/windows"
)

type App struct {
	ID, Label, Exe string
	Icon           []byte
}

const (
	iconSize = 96

	sigdnNormalDisplay         = 0
	sigdnParentRelativeParsing = 0x80018001
	siigbfIconOnly             = 0x4
	biRGB                      = 0
	dibRGBColors               = 0

	hresultFalse    = 1
	rpcEChangedMode = 0x80010106
)

const (
	slotQueryInterface          = 0
	slotRelease                 = 2
	slotShellItemBindToHandler  = 3
	slotShellItemGetDisplayName = 5
	slotShellItem2GetString     = 17
	slotEnumShellItemsNext      = 3
	slotImageFactoryGetImage    = 3
)

var (
	shell32                  = winapi.NewLazySystemDLL("shell32.dll")
	user32                   = winapi.NewLazySystemDLL("user32.dll")
	gdi32                    = winapi.NewLazySystemDLL("gdi32.dll")
	procSHGetKnownFolderItem = shell32.NewProc("SHGetKnownFolderItem")
	procGetObjectW           = gdi32.NewProc("GetObjectW")
	procGetDIBits            = gdi32.NewProc("GetDIBits")
	procDeleteObject         = gdi32.NewProc("DeleteObject")
	procGetDC                = user32.NewProc("GetDC")
	procReleaseDC            = user32.NewProc("ReleaseDC")
)

var (
	folderAppsFolder         = ole.NewGUID("{1E87508D-89C2-42F0-8A7E-645A0F50CA58}")
	iidShellItem             = ole.NewGUID("{43826D1E-E718-42EE-BC55-A1E261C37BFE}")
	iidShellItem2            = ole.NewGUID("{7E9FB0D3-919F-4307-AB2E-9B1860310C93}")
	iidEnumShellItems        = ole.NewGUID("{70629033-E363-4A28-A567-0DB78006E6D7}")
	iidShellItemImageFactory = ole.NewGUID("{BCC18B79-BA16-442F-80C4-8A59C30C463B}")
	bhidEnumItems            = ole.NewGUID("{94F60519-2850-4924-AA5A-D15E84868039}")

	pkeyLinkTargetParsingPath = propertyKey{*ole.NewGUID("{B9B4B3FC-2B51-4A42-B5D8-324146AFCF25}"), 2}
)

type propertyKey struct {
	fmtid ole.GUID
	pid   uint32
}

type bitmap struct {
	kind, width, height, widthBytes int32
	planes, bitsPixel               uint16
	bits                            uintptr
}

type bitmapInfo struct {
	size                   uint32
	width, height          int32
	planes, bitCount       uint16
	compression, sizeImage uint32
	xPelsPerMeter          int32
	yPelsPerMeter          int32
	clrUsed, clrImportant  uint32
	colors                 [1]uint32
}

func Apps(ctx context.Context, icons bool) ([]App, error) {
	var apps []App
	err := withCOM(ole.COINIT_APARTMENTTHREADED, func() error {
		var folder *comObject
		hr, _, _ := procSHGetKnownFolderItem.Call(uintptr(unsafe.Pointer(folderAppsFolder)), winapi.KF_FLAG_DEFAULT, 0,
			uintptr(unsafe.Pointer(iidShellItem)), uintptr(unsafe.Pointer(&folder)))
		if err := hresultError(hr); err != nil {
			return fmt.Errorf("apps folder: %w", err)
		}
		defer folder.release()

		var items *comObject
		if err := folder.call(slotShellItemBindToHandler, 0, uintptr(unsafe.Pointer(bhidEnumItems)),
			uintptr(unsafe.Pointer(iidEnumShellItems)), uintptr(unsafe.Pointer(&items))); err != nil {
			return fmt.Errorf("enumerate apps folder: %w", err)
		}
		defer items.release()

		for ctx.Err() == nil {
			var item *comObject
			var fetched uint32
			if err := items.call(slotEnumShellItemsNext, 1, uintptr(unsafe.Pointer(&item)), uintptr(unsafe.Pointer(&fetched))); err != nil {
				return fmt.Errorf("enumerate apps folder: %w", err)
			}
			if fetched == 0 || item == nil {
				return nil
			}
			apps = append(apps, readApp(item, icons))
			item.release()
		}
		return ctx.Err()
	})
	return apps, err
}

func readApp(item *comObject, icons bool) App {
	app := App{ID: displayName(item, sigdnParentRelativeParsing), Label: displayName(item, sigdnNormalDisplay)}
	app.Exe = linkTarget(item)
	if app.Exe == "" {
		app.Exe = exeOfAppID(app.ID, knownFolderPath)
	}
	if icons {
		app.Icon = itemIcon(item)
	}
	return app
}

func displayName(item *comObject, sigdn uint32) string {
	var name *uint16
	if err := item.call(slotShellItemGetDisplayName, uintptr(sigdn), uintptr(unsafe.Pointer(&name))); err != nil || name == nil {
		return ""
	}
	defer winapi.CoTaskMemFree(unsafe.Pointer(name))
	return winapi.UTF16PtrToString(name)
}

func linkTarget(item *comObject) string {
	item2, err := item.query(iidShellItem2)
	if err != nil {
		return ""
	}
	defer item2.release()
	var path *uint16
	if err := item2.call(slotShellItem2GetString, uintptr(unsafe.Pointer(&pkeyLinkTargetParsingPath)), uintptr(unsafe.Pointer(&path))); err != nil || path == nil {
		return ""
	}
	defer winapi.CoTaskMemFree(unsafe.Pointer(path))
	return winapi.UTF16PtrToString(path)
}

func knownFolderPath(id string) (string, bool) {
	guid, err := winapi.GUIDFromString(id)
	if err != nil {
		return "", false
	}
	path, err := winapi.KnownFolderPath((*winapi.KNOWNFOLDERID)(&guid), winapi.KF_FLAG_DEFAULT)
	return path, err == nil
}

func itemIcon(item *comObject) []byte {
	factory, err := item.query(iidShellItemImageFactory)
	if err != nil {
		return nil
	}
	defer factory.release()
	// GetImage takes SIZE by value, which the x64 and arm64 conventions pass
	// in one register as cx in the low half and cy in the high half.
	size := uint64(iconSize) | uint64(iconSize)<<32
	var hbm winapi.Handle
	if err := factory.call(slotImageFactoryGetImage, uintptr(size), siigbfIconOnly, uintptr(unsafe.Pointer(&hbm))); err != nil || hbm == 0 {
		return nil
	}
	defer procDeleteObject.Call(uintptr(hbm))
	pixels, width, height, err := bitmapPixels(hbm)
	if err != nil {
		return nil
	}
	icon, err := iconPNG(pixels, width, height)
	if err != nil {
		return nil
	}
	return icon
}

func bitmapPixels(hbm winapi.Handle) ([]byte, int, int, error) {
	var bm bitmap
	if n, _, _ := procGetObjectW.Call(uintptr(hbm), unsafe.Sizeof(bm), uintptr(unsafe.Pointer(&bm))); n == 0 {
		return nil, 0, 0, errors.New("GetObject failed")
	}
	width, height := int(bm.width), int(max(bm.height, -bm.height))
	if width == 0 || height == 0 {
		return nil, 0, 0, errors.New("empty bitmap")
	}
	info := bitmapInfo{
		size:     uint32(unsafe.Offsetof(bitmapInfo{}.colors)),
		width:    int32(width),
		height:   -int32(height),
		planes:   1,
		bitCount: 32,
	}
	pixels := make([]byte, width*height*4)
	dc, _, _ := procGetDC.Call(0)
	if dc == 0 {
		return nil, 0, 0, errors.New("GetDC failed")
	}
	defer procReleaseDC.Call(0, dc)
	lines, _, _ := procGetDIBits.Call(dc, uintptr(hbm), 0, uintptr(height),
		uintptr(unsafe.Pointer(&pixels[0])), uintptr(unsafe.Pointer(&info)), dibRGBColors)
	if int(lines) != height {
		return nil, 0, 0, errors.New("GetDIBits failed")
	}
	return pixels, width, height, nil
}

// COM needs an initialized thread, and goroutines hop between threads, so the
// call stays on one locked thread from init to uninit.
func withCOM(mode uint32, fn func() error) error {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	var hr *ole.OleError
	switch err := ole.CoInitializeEx(0, mode); {
	case err == nil, errors.As(err, &hr) && hr.Code() == hresultFalse:
		defer ole.CoUninitialize()
	case errors.As(err, &hr) && hr.Code() == rpcEChangedMode:
	default:
		return err
	}
	return fn()
}

type comObject struct {
	vtbl *[32]uintptr
}

//go:uintptrescapes
func (o *comObject) call(slot int, args ...uintptr) error {
	hr, _, _ := syscall.SyscallN(o.vtbl[slot], append([]uintptr{uintptr(unsafe.Pointer(o))}, args...)...)
	return hresultError(hr)
}

func (o *comObject) query(iid *ole.GUID) (*comObject, error) {
	var out *comObject
	if err := o.call(slotQueryInterface, uintptr(unsafe.Pointer(iid)), uintptr(unsafe.Pointer(&out))); err != nil {
		return nil, err
	}
	return out, nil
}

func (o *comObject) release() {
	syscall.SyscallN(o.vtbl[slotRelease], uintptr(unsafe.Pointer(o)))
}

func hresultError(hr uintptr) error {
	if int32(hr) < 0 {
		return ole.NewError(hr)
	}
	return nil
}
