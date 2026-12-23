// frpc as a static library for the iOS app (our wrapper; frp itself is Apache-2.0, fatedier/frp).
//
// iOS lets an app start no second process, so frpc cannot be run as a program there. This package is
// built with `go build -buildmode=c-archive` (GOOS=ios) by build-ios.sh in CI and linked into the app;
// the Kotlin side calls the C functions in capi.go through cinterop (shared/src/nativeInterop/cinterop/frpc.def).
//
// Lifecycle: tph_frpc_start(path to frpc.toml) loads and validates the config like `frpc -c`, then
// runs the client service in the background; tph_frpc_stop() closes it; tph_frpc_state() reports.
// frpc's log goes where the config's log.to says (the app sets a file it follows into the console).
package main

import (
	"context"
	"fmt"
	"sync"
	"time"

	"github.com/fatedier/frp/client"
	"github.com/fatedier/frp/pkg/config"
	"github.com/fatedier/frp/pkg/config/source"
	"github.com/fatedier/frp/pkg/config/v1/validation"
	"github.com/fatedier/frp/pkg/policy/featuregate"
	"github.com/fatedier/frp/pkg/policy/security"
	"github.com/fatedier/frp/pkg/util/log"
	"github.com/fatedier/frp/pkg/util/version"
)

const (
	stateStopped = 0
	stateRunning = 1
	stateExited  = 2 // the service ended on its own (see tph_frpc_last_error)
)

var (
	mu        sync.Mutex
	svc       *client.Service
	cancel    context.CancelFunc
	state     = stateStopped
	lastError string
)

func setError(err error) {
	if err == nil {
		lastError = ""
	} else {
		lastError = err.Error()
	}
}

// start loads cfgPath the way `frpc -c cfgPath` does and runs the service in the background. Caller holds mu.
func start(cfgPath string) error {
	result, err := config.LoadClientConfigResult(cfgPath, true)
	if err != nil {
		return err
	}
	if len(result.Common.FeatureGates) > 0 {
		if err := featuregate.SetFromMap(result.Common.FeatureGates); err != nil {
			return err
		}
	}
	configSource := source.NewConfigSource()
	if err := configSource.ReplaceAll(result.Proxies, result.Visitors); err != nil {
		return fmt.Errorf("failed to set config source: %w", err)
	}
	aggregator := source.NewAggregator(configSource)
	proxyCfgs, visitorCfgs, err := aggregator.Load()
	if err != nil {
		return fmt.Errorf("failed to load config from sources: %w", err)
	}
	proxyCfgs, visitorCfgs = config.FilterClientConfigurers(result.Common, proxyCfgs, visitorCfgs)
	proxyCfgs = config.CompleteProxyConfigurers(proxyCfgs)
	visitorCfgs = config.CompleteVisitorConfigurers(visitorCfgs)
	unsafe := security.NewUnsafeFeatures(nil)
	if _, err := validation.ValidateAllClientConfig(result.Common, proxyCfgs, visitorCfgs, unsafe); err != nil {
		return err
	}
	cfg := result.Common
	log.InitLogger(cfg.Log.To, cfg.Log.Level, int(cfg.Log.MaxDays), cfg.Log.DisablePrintColor)
	log.Infof("frpc %s (in-app library) starting with %s", version.Full(), cfgPath)
	s, err := client.NewService(client.ServiceOptions{
		Common:                 cfg,
		ConfigSourceAggregator: aggregator,
		UnsafeFeatures:         unsafe,
		ConfigFilePath:         cfgPath,
	})
	if err != nil {
		return err
	}
	ctx, c := context.WithCancel(context.Background())
	svc = s
	cancel = c
	state = stateRunning
	go func() {
		runErr := s.Run(ctx)
		mu.Lock()
		defer mu.Unlock()
		if svc == s {
			svc = nil
			cancel = nil
			if ctx.Err() == nil {
				state = stateExited
				if runErr == nil {
					runErr = fmt.Errorf("frpc stopped")
				}
				setError(runErr)
				log.Warnf("frpc service ended: %v", runErr)
			} else {
				state = stateStopped
			}
		}
	}()
	return nil
}

// stop closes the running service (if any) and waits up to a second for it to end.
func stop() {
	mu.Lock()
	s, c := svc, cancel
	svc, cancel = nil, nil
	state = stateStopped
	mu.Unlock()
	if s == nil {
		return
	}
	if c != nil {
		c()
	}
	done := make(chan struct{})
	go func() {
		s.Close()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(time.Second):
	}
}

func currentState() (int, string) {
	mu.Lock()
	defer mu.Unlock()
	return state, lastError
}

// Empty for the c-archive build; the frpcselftest build tag runs a Linux check instead.
func main() { selfTestMain() }
