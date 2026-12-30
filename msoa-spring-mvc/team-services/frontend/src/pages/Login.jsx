import { useState } from "react";
import { useLocation } from "react-router-dom";
import { Alert, Button, Container, Paper, Stack, Typography } from "@mui/material";
import { useAuth } from "../context/AuthContext";

export default function Login() {
  const { login, register } = useAuth();
  const location = useLocation();
  const [error, setError] = useState("");
  const destination = location.state?.from || "/";

  async function start(action) {
    try {
      await action(destination);
    } catch (failure) {
      setError(failure.message);
    }
  }

  return (
    <Container maxWidth="sm" sx={{ py: 6 }}>
      <Paper variant="outlined" sx={{ p: 4 }}>
        <Stack spacing={2}>
          <Typography component="h1" variant="h4">Connexion</Typography>
          {error && <Alert severity="error">{error}</Alert>}
          <Button variant="contained" onClick={() => start(login)}>Se connecter</Button>
          <Button onClick={() => start(register)}>Créer un compte</Button>
        </Stack>
      </Paper>
    </Container>
  );
}
