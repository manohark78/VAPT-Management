import React from 'react';
import { Shell } from '../components/layout/Shell';
import { ThemeProvider } from '../styles/Theme';

export const App: React.FC = () => {
  return (
    <ThemeProvider>
      <Shell />
    </ThemeProvider>
  );
};
