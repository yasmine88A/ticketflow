const catalogueDate = new Intl.DateTimeFormat('fr-FR', {
  timeZone: 'UTC', dateStyle: 'medium', timeStyle: 'short'
});

export function catalogueDateLabel(startsAtLocal: string): string {
  // Format the wall clock supplied by Event Service without a second conversion.
  return catalogueDate.format(new Date(startsAtLocal + 'Z'));
}
