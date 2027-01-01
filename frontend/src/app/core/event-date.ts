const eventDate = new Intl.DateTimeFormat('fr-MA', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Africa/Casablanca'
});

export function formatEventDate(instant: string): string {
  return eventDate.format(new Date(instant));
}
