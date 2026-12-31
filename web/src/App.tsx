import React, { useCallback, useEffect, useState } from 'react';
import { platform } from './platform/adapter';
import { AppProvider } from './state/AppContext';
import { LandingPage } from './pages/LandingPage';
import { WebApp } from './pages/WebApp';

function resolveRoute(): 'landing' | 'app' {
  const path = window.location.pathname.replace(/\/+$/, '') || '/';
  const params = new URLSearchParams(window.location.search);
  const forceLanding = params.get('landing') === '1';

  if (path.startsWith('/app')) return 'app';
  if (!forceLanding && platform.isStandalonePWA) {
    window.history.replaceState({}, '', '/app');
    return 'app';
  }
  return 'landing';
}

const RouterShell: React.FC = () => {
  const [route, setRoute] = useState<'landing' | 'app'>(() => resolveRoute());

  useEffect(() => {
    const onPop = () => setRoute(resolveRoute());
    window.addEventListener('popstate', onPop);
    return () => window.removeEventListener('popstate', onPop);
  }, []);

  const goApp = useCallback(() => {
    window.history.pushState({}, '', '/app');
    setRoute('app');
    window.scrollTo({ top: 0 });
  }, []);

  const goLanding = useCallback(() => {
    window.history.pushState({}, '', '/?landing=1');
    setRoute('landing');
    window.scrollTo({ top: 0 });
  }, []);

  return route === 'app' ? <WebApp onOpenLanding={goLanding} /> : <LandingPage onOpenApp={goApp} />;
};

export const App: React.FC = () => (
  <AppProvider>
    <RouterShell />
  </AppProvider>
);

export default App;
