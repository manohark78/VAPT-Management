import React, { useState } from 'react';
import { request, ApiResponse } from '../../api/httpClient';
import { cibilLogo } from '../../styles/brand';
import { ThemeToggle } from '../../styles/Theme';

export interface UserScope {
  id: number;
  ipAddress: string | null;
  applicationName: string | null;
}

export interface AuthUser {
  id: number;
  email: string;
  fullName: string;
  role: string;
  status: string;
  scopes: UserScope[];
}

interface LoginFormProps {
  onLoginSuccess: (user: AuthUser) => void;
}

export const LoginForm: React.FC<LoginFormProps> = ({ onLoginSuccess }) => {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const [sso,setSso]=useState(false);
  React.useEffect(()=>{void request<ApiResponse<boolean>>('/api/auth/sso')
    .then(result=>setSso(result.data===true)).catch(()=>setSso(false));},[]);
  const signInWithCertificate=async()=>{
    setLoading(true);setError(null);
    try{
      const response=await request<ApiResponse<AuthUser>>('/api/auth/sso',{method:'POST'});
      if(!response.data) throw new Error();
      onLoginSuccess(response.data);
    }catch{setError('Enterprise sign-in requires your company certificate and an active account.');}
    finally{setLoading(false);}
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setLoading(true);

    try {
      const response = await request<ApiResponse<AuthUser>>('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({ email, password }),
      });

      if (response.success && response.data) {
        onLoginSuccess(response.data);
      } else {
        setError(response.error?.message || 'Login failed');
      }
    } catch (err: unknown) {
      if (err && typeof err === 'object' && 'error' in err) {
        const apiErr = (err as ApiResponse<unknown>).error;
        setError(apiErr?.message || 'Invalid credentials or server error');
      } else {
        setError('Network error or server unreachable');
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <main className="account-page">
      <div className="login-card">
        <div className="login-banner">
          <img className="login-logo" src={cibilLogo} alt="TransUnion CIBIL" width="168" height="45" />
          <h2>VAPT Management Platform</h2>
          <p>TransUnion CIBIL Information Security</p>
        </div>

        <form onSubmit={handleSubmit} className="login-form">
          {sso && <button type="button" className="secondary-button" disabled={loading} onClick={()=>void signInWithCertificate()}>Sign in with company certificate</button>}
          {error && (
            <div className="inline-error" role="alert">
              {error}
            </div>
          )}

          <label htmlFor="email">
            Email Address
            <input
              id="email"
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="name@transunion.com"
              autoComplete="username"
            />
          </label>

          <label htmlFor="password">
            Password
            <input
              id="password"
              type="password"
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Enter your password"
              autoComplete="current-password"
            />
          </label>

          <button type="submit" className="primary-button" disabled={loading} style={{ width: '100%', padding: '0.72rem' }}>
            {loading ? 'Authenticating...' : 'Sign In'}
          </button>

          <div className="login-footer">
            Authorized Personnel Only · Local Application Authentication
            <ThemeToggle />
          </div>
        </form>
      </div>
    </main>
  );
};
