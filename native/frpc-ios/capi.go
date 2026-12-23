package main

// C API of the in-app frpc library (see frpclib.go). Built only with cgo (the c-archive for iOS).

/*
#include <stdlib.h>
*/
import "C"

import (
	"fmt"
	"unsafe"

	"github.com/fatedier/frp/pkg/util/version"
)

var errBuf *C.char

// tph_frpc_start starts frpc with the TOML config at cfgPath. Returns 0, or -1 (see tph_frpc_last_error).
//
//export tph_frpc_start
func tph_frpc_start(cfgPath *C.char) C.int {
	path := C.GoString(cfgPath)
	mu.Lock()
	defer mu.Unlock()
	if svc != nil {
		setError(fmt.Errorf("frpc is already running"))
		return -1
	}
	if err := start(path); err != nil {
		state = stateExited
		setError(err)
		return -1
	}
	setError(nil)
	return 0
}

// tph_frpc_stop closes the running service (if any) and waits up to a second for it to end.
//
//export tph_frpc_stop
func tph_frpc_stop() { stop() }

// tph_frpc_state: 0 stopped, 1 running, 2 ended on its own.
//
//export tph_frpc_state
func tph_frpc_state() C.int {
	s, _ := currentState()
	return C.int(s)
}

// tph_frpc_last_error returns the last error (valid until the next call); "" for none.
//
//export tph_frpc_last_error
func tph_frpc_last_error() *C.char {
	_, e := currentState()
	mu.Lock()
	defer mu.Unlock()
	if errBuf != nil {
		C.free(unsafe.Pointer(errBuf))
	}
	errBuf = C.CString(e)
	return errBuf
}

// tph_frpc_version returns frp's version string (a new C string per call; called once).
//
//export tph_frpc_version
func tph_frpc_version() *C.char {
	return C.CString(version.Full())
}
